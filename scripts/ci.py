"""Select native checks against the PR merge tree or the entire push to main."""

import json
import os
import subprocess
from pathlib import Path

from release import check_pr


NATIVE_INPUTS = (
    "tooling", "samples", ":(exclude,glob)**/*.md",
    "gradle", "gradlew", "gradlew.bat", "gradle.properties", "build.gradle.kts",
    "settings.gradle.kts", ".github/workflows/android.yml",
)


def needs_native(event, repo):
    if "pull_request" in event:
        pr = event["pull_request"]
        if check_pr(pr, repo):
            # The actual release push changes the catalog and must run native tests.
            return False
        before = pr["base"]["sha"]
    else:
        before = event["before"]

    # Treat deletions and moves out of the build as changes. If a force-push
    # made the previous commit unavailable, run the full suite to be safe.
    diff = subprocess.run(["git", "diff", "--quiet", "--no-renames", before, "HEAD", "--", *NATIVE_INPUTS])
    return diff.returncode != 0


if __name__ == "__main__":
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    native = needs_native(event, os.environ["GITHUB_REPOSITORY"])
    print(f"native={str(native).lower()}")
