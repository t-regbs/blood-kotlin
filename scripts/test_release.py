import os
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import release
from ci import needs_native
from release import CATALOG, DOCS, check_pr, git, plan, prepare, release_notes


REPO = "owner/repo"


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        work = TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(work.name)
        git("init", "-q", "-b", "main")
        git("config", "user.email", "test@example.org")
        git("config", "user.name", "Release test")
        git("config", "commit.gpgsign", "false")
        git("remote", "add", "origin", ".")
        self.compiler = Path.cwd() / "tooling/src/main/Compiler.kt"
        compiler = patch.object(release, "COMPILER", self.compiler)
        compiler.start()
        self.addCleanup(compiler.stop)
        self.compiler.parent.mkdir(parents=True)
        self.compiler.write_text('internal const val BLOOD_VERSION = "0.0.19"\n')
        Path(CATALOG).parent.mkdir()
        Path(CATALOG).write_text('[versions]\nblood = "0.1.0"\n')
        Path("CHANGELOG.md").write_text("# Changelog\n\n## Unreleased\n\n- Raise the iOS minimum.\n")
        for name in DOCS:
            Path(name).parent.mkdir(parents=True, exist_ok=True)
            Path(name).write_text('Plugin version 0.1.0 requires Blood 0.0.19.\nversion "0.1.0" [link](/0.1.0)\n')
        self.initial = self.commit("Initial release")
        git("tag", "v0.1.0")

    def commit(self, message):
        git("add", ".")
        git("commit", "-qm", message)
        return git("rev-parse", "HEAD")

    def proposal(self):
        self.compiler.write_text('internal const val BLOOD_VERSION = "0.0.23"\n')
        before = self.commit("Update compiler")
        self.assertEqual(plan({"before": self.initial}, REPO, before, "auto"), ("propose", "0.2.0"))
        sha = self.commit("Release 0.2.0")
        return {
            "merged_at": "today", "merge_commit_sha": sha, "user": {"login": "github-actions[bot]"},
            "base": {"ref": "main", "sha": before},
            "head": {"ref": "automation/release-0.2.0", "repo": {"full_name": REPO}},
        }

    def test_release_requires_an_authorized_merge_and_keeps_docs_in_sync(self):
        pr = self.proposal()
        self.assertFalse(needs_native({"pull_request": pr}, REPO))
        self.assertTrue(needs_native({"before": pr["base"]["sha"]}, REPO))
        for name in DOCS:
            text = Path(name).read_text()
            self.assertIn("Plugin version 0.2.0 requires Blood 0.0.23.", text)
            self.assertIn('version "0.2.0" [link](/0.2.0)', text)
        self.assertIn("Raise the iOS minimum", release_notes("0.2.0"))
        self.assertIn("Update compiler", release_notes("0.2.0"))
        with patch.object(release, "merged_prs", return_value=[pr]):
            event = {"before": pr["base"]["sha"]}
            sha = pr["merge_commit_sha"]
            self.assertEqual(plan(event, REPO, sha, "auto"), ("publish", "0.2.0"))
            git("tag", "v0.2.0")
            with self.assertRaisesRegex(ValueError, "Tag already exists"):
                plan(event, REPO, sha, "auto")

    def test_no_publication_from_a_direct_push_wrong_commit_or_untrusted_pr(self):
        pr = self.proposal()
        event = {"before": pr["base"]["sha"]}
        for prs in ([], [pr | {"merged_at": None}], [pr | {"merge_commit_sha": "other"}],
                    [pr | {"user": {"login": "human"}}], [pr | {"head": pr["head"] | {"ref": "other"}}],
                    [pr | {"head": pr["head"] | {"repo": {"full_name": "fork/repo"}}}]):
            with patch.object(release, "merged_prs", return_value=prs), self.assertRaises(ValueError):
                plan(event, REPO, pr["merge_commit_sha"], "auto")
        with self.assertRaises(ValueError):
            needs_native({"pull_request": pr | {"user": {"login": "human"}}}, REPO)

    def test_ci_checks_the_full_push_and_detects_moves_out_of_native_inputs(self):
        pr = {"pull_request": {"base": {"sha": self.initial}}}
        for name in (*DOCS, "scripts/ci.py", "config/detekt.yml", ".github/workflows/retry-runner.yml"):
            Path(name).parent.mkdir(parents=True, exist_ok=True)
            Path(name).write_text("Portable changes")
        docs = self.commit("No native changes")
        self.assertFalse(needs_native(pr, REPO))
        self.assertFalse(needs_native({"before": self.initial}, REPO))
        self.compiler.rename("docs/Compiler.kt")
        self.commit("Move compiler out of the build")
        Path("README.md").write_text("More docs")
        self.commit("Docs at the tip")
        self.assertTrue(needs_native(pr, REPO))
        self.assertTrue(needs_native({"before": docs}, REPO))

    def test_ci_runs_native_tests_on_build_changes(self):
        for name in ("gradle/wrapper/gradle-wrapper.properties", "settings.gradle.kts",
                     "samples/probe/src/main/blood/lib.blood", ".github/workflows/android.yml", CATALOG):
            with self.subTest(name=name):
                before = git("rev-parse", "HEAD")
                Path(name).parent.mkdir(parents=True, exist_ok=True)
                with Path(name).open("a") as file:
                    file.write("Changed build input")
                self.commit("Change build")
                self.assertTrue(needs_native({"pull_request": {"base": {"sha": before}}}, REPO))

    def test_release_cannot_smuggle_other_dependencies_or_code(self):
        pr = self.proposal()
        with Path(CATALOG).open("a") as catalog:
            catalog.write('kotlin = "other"\n')
        self.commit("Change dependency")
        with self.assertRaisesRegex(ValueError, "dependency"):
            check_pr(pr, REPO)
        self.compiler.write_text("unexpected code")
        self.commit("Change code")
        with self.assertRaisesRegex(ValueError, "must change only"):
            check_pr(pr, REPO)

    def test_docs_are_skipped_and_a_plugin_fix_proposes_a_patch(self):
        Path("README.md").write_text("New guide")
        self.commit("Docs only")
        self.assertIsNone(prepare("0.1.0", "auto"))
        (self.compiler.parent / "Fix.kt").write_text("fun fix() {}")
        self.commit("Fix a bug")
        self.assertEqual(prepare("0.1.0", "auto"), "0.1.1")

    def test_manual_dispatch_only_proposes_a_version(self):
        self.assertEqual(plan({}, REPO, self.initial, "major"), ("propose", "1.0.0"))

    def test_recovery_publishes_the_reviewed_merge_instead_of_the_workflow_fix(self):
        pr = self.proposal()
        merge = pr["merge_commit_sha"]
        Path("workflow.yml").write_text("Fixed secret forwarding")
        tip = self.commit("Fix the release workflow")
        self.assertEqual(plan({"before": merge}, REPO, tip, "auto"), ("skip", None))
        with patch.object(release, "merged_prs", return_value=[pr]) as lookup:
            self.assertEqual(plan({}, REPO, tip, "auto", merge), ("publish", "0.2.0"))
            lookup.assert_called_once_with(REPO, merge)
        self.assertEqual(git("rev-parse", "HEAD"), merge)
        git("tag", "v0.2.0")
        git("checkout", "-q", "main")
        with self.assertRaisesRegex(ValueError, "Tag already exists"):
            release.checkout_pending_release(merge)

    def test_recovery_rejects_unrelated_refs_and_rechecks_release_authorization(self):
        pr = self.proposal()
        merge = pr["merge_commit_sha"]
        for ref in ("HEAD", merge[:7], self.initial, pr["base"]["sha"]):
            with self.subTest(ref=ref), self.assertRaisesRegex(ValueError, "full SHA"):
                release.checkout_pending_release(ref)
        with patch.object(release, "merged_prs", return_value=[]):
            with self.assertRaisesRegex(ValueError, "merged release PR"):
                plan({}, REPO, merge, "auto", merge)
        with Path(CATALOG).open("a") as catalog:
            catalog.write('other = "1.2.3"\n')
        unchanged_version = self.commit("Change a dependency")
        with self.assertRaisesRegex(ValueError, "did not change the plugin version"):
            release.checkout_pending_release(unchanged_version)
