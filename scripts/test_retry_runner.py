import unittest
from unittest.mock import call, patch

from retry_runner import retry


RUN = {
    "id": 42, "run_attempt": 1, "status": "completed", "conclusion": "failure",
    "path": ".github/workflows/android.yml", "event": "push", "head_branch": "main",
}
NATIVE = {
    "id": 72, "name": "native", "labels": ["macos-15"], "conclusion": "cancelled", "run_attempt": 1,
    "runner_id": 0, "runner_name": "", "steps": [], "check_run_url": "https://api.github.com/check-runs/83",
}
ERROR = {
    "annotation_level": "failure",
    "message": "The job was not acquired by Runner of type hosted even after multiple attempts",
}
LINUX_OK = {"name": "linux", "conclusion": "success", "run_attempt": 1}
SKIPPED = {"name": "release", "conclusion": "skipped"}


class RetryRunnerTest(unittest.TestCase):
    def attempt(self, jobs, run=RUN, annotations=(ERROR,), current=None):
        results = [{"total_count": len(jobs), "jobs": jobs}, annotations, current or run]
        with (patch("retry_runner.api", side_effect=results) as api,
              patch("retry_runner.subprocess.run") as post, patch("builtins.print")):
            retry(run, "owner/repo")
        return api, post

    def test_retries_only_the_unassigned_job_and_accepts_a_partial_second_attempt(self):
        first = [LINUX_OK, NATIVE | {"id": 71}, SKIPPED]
        for attempt, jobs in [(1, [LINUX_OK, NATIVE, SKIPPED]), (2, [*first, NATIVE | {"run_attempt": 2}, SKIPPED])]:
            api, post = self.attempt(jobs, run=RUN | {"run_attempt": attempt})
            self.assertEqual(api.call_args_list, [
                call("repos/owner/repo/actions/runs/42/jobs?filter=all&per_page=100"),
                call("repos/owner/repo/check-runs/83/annotations"),
                call("repos/owner/repo/actions/runs/42"),
            ])
            post.assert_called_once_with(["gh", "api", "--method", "POST", "repos/owner/repo/actions/jobs/72/rerun"],
                                         check=True)

    def test_linux_assignment_failure_on_a_pr(self):
        linux = NATIVE | {"name": "linux", "labels": ["ubuntu-latest"], "conclusion": "failure"}
        _, post = self.attempt([linux, SKIPPED], run=RUN | {"event": "pull_request", "head_branch": "feature"})
        post.assert_called_once()

    def test_never_retries_executed_jobs_release_jobs_or_unrelated_failures(self):
        for change in ({"steps": [{"name": "Tests"}]}, {"runner_id": 1}, {"runner_name": "Mac"},
                       {"labels": ["self-hosted"]}, {"name": "release / central"}, {"conclusion": "success"}):
            with self.subTest(change=change):
                self.attempt([NATIVE | change])[1].assert_not_called()
        self.attempt([NATIVE, LINUX_OK | {"conclusion": "failure"}])[1].assert_not_called()
        prior = {"name": "release / plan", "conclusion": "success", "run_attempt": 1}
        self.attempt([prior, NATIVE | {"run_attempt": 2}], run=RUN | {"run_attempt": 2})[1].assert_not_called()
        for annotations in ([], [ERROR | {"annotation_level": "notice"}], [ERROR | {"message": "Build failed"}]):
            self.attempt([NATIVE], annotations=annotations)[1].assert_not_called()

    def test_ignores_cancelled_stale_unrelated_and_exhausted_runs(self):
        for change in ({"conclusion": "cancelled"}, {"run_attempt": 3}, {"event": "workflow_dispatch"},
                       {"head_branch": "other"}, {"path": ".github/workflows/release.yml"}):
            api, post = self.attempt([NATIVE], run=RUN | change)
            api.assert_not_called()
            post.assert_not_called()
        for change in ({"run_attempt": 2}, {"status": "in_progress"}, {"conclusion": "success"}):
            self.attempt([NATIVE], current=RUN | change)[1].assert_not_called()
