"""Prepare a plugin release PR, or recognize its merge after main CI passes."""

import json
import os
import re
import subprocess
import sys
from pathlib import Path

from update_blood import COMPILER, VERSION_LINE


CATALOG = "gradle/libs.versions.toml"
DOCS = ("README.md", "docs/installation.md", "samples/multiplatform/README.md")
PLUGIN_FILES = ("tooling/src/main", "tooling/build.gradle.kts", CATALOG)
PLUGIN_VERSION = re.compile(r'^blood = "([0-9]+\.[0-9]+\.[0-9]+)"$', re.M)


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def version_at(ref):
    version, = PLUGIN_VERSION.findall(git("show", f"{ref}:{CATALOG}"))
    return version


def bump_version(current, bump):
    parts = list(map(int, current.split(".")))
    index = ("major", "minor", "patch").index(bump)
    parts[index] += 1
    parts[index + 1:] = [0] * (2 - index)
    return ".".join(map(str, parts))


def updated_docs(source, old, new, compiler):
    source = source.replace(f'version "{old}"', f'version "{new}"')
    source = source.replace(f"/{old})", f"/{new})")
    return re.sub(rf"Plugin version {re.escape(old)} requires Blood [0-9.]+\.",
                  f"Plugin version {new} requires Blood {compiler}.", source)


def release_notes(version):
    changelog = Path("CHANGELOG.md").read_text()
    heading = f"\n## {version}\n"
    if changelog.count(heading) != 1:
        raise ValueError(f"Missing or duplicate changelog entry for {version}")
    return changelog.split(heading)[1].split("\n## ")[0].strip()


def change_list(tag):
    history = git("log", "--first-parent", "--format=%h%x00%s%x00%b%x1e", f"{tag}..HEAD", "--", *PLUGIN_FILES)
    for commit in history.split("\x1e"):
        if commit.strip():
            sha, subject, body = commit.strip().split("\0", 2)
            merge = re.match(r"Merge pull request (#\d+) from ", subject)
            if merge and body.strip():
                yield f"- {body.strip().splitlines()[0]} ({merge[1]})"
            else:
                yield f"- {subject} ({sha})"


def prepare(current, bump):
    tag = f"v{current}"
    compiler, = VERSION_LINE.findall(COMPILER.read_text())
    if bump == "auto":
        if not git("diff", "--name-only", tag, "HEAD", "--", *PLUGIN_FILES):
            return None
        previous, = VERSION_LINE.findall(git("show", f"{tag}:{COMPILER.relative_to(Path.cwd())}"))
        bump = "minor" if compiler != previous else "patch"
    version = bump_version(current, bump)

    catalog = Path(CATALOG)
    catalog.write_text(PLUGIN_VERSION.sub(f'blood = "{version}"', catalog.read_text()))
    for name in DOCS:
        path = Path(name)
        path.write_text(updated_docs(path.read_text(), current, version, compiler))

    entry = "\n".join([f"## {version}\n\n- Requires Blood {compiler}.", *change_list(tag)])
    changelog = Path("CHANGELOG.md")
    heading = "## Unreleased\n"
    if changelog.read_text().count(heading) != 1:
        raise ValueError("Expected one Unreleased section in CHANGELOG.md")
    changelog.write_text(changelog.read_text().replace(heading, f"{heading}\n{entry}\n"))
    return version


def is_release_pr(pr, repo, version):
    return (
        pr["base"]["ref"] == "main" and pr["head"]["repo"]["full_name"] == repo
        and pr["head"]["ref"] == f"automation/release-{version}"
        and pr["user"]["login"] == "github-actions[bot]"
    )


def check_pr(pr, repo):
    """Return True only for a validated, version-only release proposal."""
    before = pr["base"]["sha"]
    current = version_at("HEAD")
    if version_at(before) == current:
        return False
    if not is_release_pr(pr, repo, current):
        raise ValueError("Use the Release Gradle plugins workflow to propose plugin version changes")
    validate_release(before, current)
    return True


def validate_release(before, current):
    previous = version_at(before)
    if current not in {bump_version(previous, kind) for kind in ("patch", "minor", "major")}:
        raise ValueError(f"Invalid release version change from {previous} to {current}")
    changes = set(git("diff", "--name-only", before, "HEAD").splitlines())
    if changes != {CATALOG, *DOCS, "CHANGELOG.md"}:
        raise ValueError("A release PR must change only the version catalog, install examples and changelog")
    expected = PLUGIN_VERSION.sub(f'blood = "{current}"', git("show", f"{before}:{CATALOG}"))
    if expected != Path(CATALOG).read_text().strip():
        raise ValueError("A release PR cannot change other dependency versions")
    compiler, = VERSION_LINE.findall(COMPILER.read_text())
    if f"Requires Blood {compiler}." not in release_notes(current):
        raise ValueError("Refresh the release notes for the current compiler")
    for name in DOCS:
        expected = updated_docs(git("show", f"{before}:{name}"), previous, current, compiler)
        if expected != Path(name).read_text().strip():
            raise ValueError(f"Refresh the installation examples in {name}")


def merged_prs(repo, sha):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/commits/{sha}/pulls"]))


def checkout_pending_release(sha):
    # Resolve the candidate from main before using any caller-supplied revision.
    latest = git("log", "-1", "--first-parent", "--format=%H", "HEAD", "--", CATALOG)
    if not latest or sha != latest:
        raise ValueError("Expected the full SHA of the latest release merge on main")
    current = version_at(latest)
    if version_at(f"{latest}^") == current:
        raise ValueError("The latest catalog change did not change the plugin version")
    if git("tag", "--list", f"v{current}"):
        raise ValueError("Tag already exists. Check the prior release before retrying.")
    git("checkout", "--detach", latest)


def plan(event, repo, sha, bump, retry_release=""):
    if retry_release:
        checkout_pending_release(retry_release)
        sha = retry_release
        before = git("rev-parse", "HEAD^")
    else:
        before = event.get("before")
    current = version_at("HEAD")
    if before and version_at(before) != current:
        prs = merged_prs(repo, sha)
        if not any(pr["merged_at"] and pr["merge_commit_sha"] == sha and is_release_pr(pr, repo, current)
                   for pr in prs):
            raise ValueError("Plugin version changed outside a merged release PR. Refusing publication.")
        validate_release(before, current)
        if git("tag", "--list", f"v{current}"):
            raise ValueError("Tag already exists. Check the prior release before retrying.")
        return "publish", current

    # Older builds can finish after newer pushes. Only propose from the current tip.
    if git("ls-remote", "--exit-code", "origin", "refs/heads/main").split()[0] != sha:
        return "skip", None
    if not git("tag", "--list", f"v{current}"):
        print(f"Waiting for v{current}. Check the previous release run.", file=sys.stderr)
        return "skip", None
    return "propose", prepare(current, bump)


if __name__ == "__main__":
    if sys.argv[1] == "notes":
        print(release_notes(sys.argv[2]))
    elif sys.argv[1] == "checkout":
        checkout_pending_release(os.environ["RETRY_RELEASE"])
    elif sys.argv[1] == "check":
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        check_pr(event["pull_request"], os.environ["GITHUB_REPOSITORY"])
    elif sys.argv[1] == "plan":
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        action, version = plan(event, os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_SHA"],
                               os.getenv("BUMP") or "auto", os.getenv("RETRY_RELEASE"))
        if version:
            with open(os.environ["GITHUB_OUTPUT"], "a") as output:
                print(f"{action}={version}", file=output)
                if action == "publish":
                    print(f"commit={git('rev-parse', 'HEAD')}", file=output)
        else:
            print("No new release to propose.")
