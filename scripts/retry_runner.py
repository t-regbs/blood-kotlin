"""Recover a CI job that never acquired a GitHub-hosted runner."""

import json
import os
import subprocess
from pathlib import Path


RUNNERS = {"linux": "ubuntu-latest", "native": "macos-15"}
ASSIGNMENT_ERROR = "The job was not acquired by Runner of type hosted"


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", path]))


def retry(run, repo):
    attempt = run["run_attempt"]
    if (attempt not in (1, 2) or run["conclusion"] != "failure"
            or run["path"] != ".github/workflows/android.yml"
            or not (run["event"] == "pull_request" or
                    (run["event"] == "push" and run["head_branch"] == "main"))):
        return

    base = f"repos/{repo}/actions/runs/{run['id']}"
    result = api(f"{base}/jobs?filter=all&per_page=100")
    if result["total_count"] != len(result["jobs"]):
        return
    # A retry also runs dependents. Check every attempt for a release that already started.
    active = [j for j in result["jobs"] if j["conclusion"] != "skipped"]
    if any(j["name"] not in RUNNERS for j in active):
        return
    jobs = [j for j in active if j["run_attempt"] == attempt and j["conclusion"] != "success"]
    if len(jobs) != 1:
        return
    job = jobs[0]
    # GitHub can mark an unassigned job cancelled even though the run failed.
    if (job["labels"] != [RUNNERS[job["name"]]]
            or job["conclusion"] not in ("failure", "cancelled")
            or job["runner_id"] or job["runner_name"] or job["steps"] != []):
        return

    check_id = int(job["check_run_url"].rsplit("/", 1)[1])
    annotations = api(f"repos/{repo}/check-runs/{check_id}/annotations")
    if not any(a["annotation_level"] == "failure" and a["message"].startswith(ASSIGNMENT_ERROR)
               for a in annotations):
        return

    # A maintainer might already have started a rerun.
    current = api(base)
    if current["run_attempt"] != attempt or current["status"] != "completed" or current["conclusion"] != "failure":
        return
    print(f"Retrying {job['name']} for run {run['id']} (attempt {attempt + 1} of 3)")
    subprocess.run(["gh", "api", "--method", "POST", f"repos/{repo}/actions/jobs/{job['id']}/rerun"], check=True)


if __name__ == "__main__":
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    retry(event["workflow_run"], os.environ["GITHUB_REPOSITORY"])
