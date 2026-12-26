import os
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import release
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
        check_pr(pr, REPO)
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
            check_pr(pr | {"user": {"login": "human"}}, REPO)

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
