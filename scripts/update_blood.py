"""Update the compiler pin from the latest published anomalyco/blood release."""

import json
import re
import subprocess
import sys
from pathlib import Path

COMPILER = Path(__file__).resolve().parents[1] / (
    "tooling/src/main/kotlin/com/timiaregbesola/blood/android/BloodCompiler.kt"
)
VERSION = r"[0-9]+\.[0-9]+\.[0-9]+"
SHA256 = r"[0-9a-f]{64}"
VERSION_LINE = re.compile(rf'^internal const val BLOOD_VERSION = "({VERSION})"$', re.M)
DIGEST_LINE = re.compile(rf'^private const val SHA256 = "({SHA256})"$', re.M)


def update_pin(path, release):
    tag = release["tag_name"]
    if release["draft"] or release["prerelease"] or release.get("immutable") is not True:
        raise ValueError("Expected an immutable, published Blood release")
    if not re.fullmatch(f"v{VERSION}", tag):
        raise ValueError("Expected a Blood release tag of the form vX.Y.Z")
    version = tag[1:]
    name = f"blood-{version}-macos-arm64.tar.gz"
    assets = [a for a in release["assets"] if a["name"] == name]
    if len(assets) != 1 or not re.fullmatch(f"sha256:{SHA256}", assets[0].get("digest") or ""):
        raise ValueError(f"Expected one {name} with a SHA-256 digest")
    digest = assets[0]["digest"].split(":")[1]

    source = path.read_text()
    old_version, = VERSION_LINE.findall(source)
    old_digest, = DIGEST_LINE.findall(source)
    if version == old_version and digest != old_digest:
        raise ValueError(f"Checksum changed for the pinned Blood {version}")
    if tuple(map(int, version.split("."))) <= tuple(map(int, old_version.split("."))):
        return None

    source = VERSION_LINE.sub(f'internal const val BLOOD_VERSION = "{version}"', source)
    path.write_text(DIGEST_LINE.sub(f'private const val SHA256 = "{digest}"', source))
    return version


if __name__ == "__main__":
    latest = subprocess.check_output(["gh", "api", "repos/anomalyco/blood/releases/latest"])
    updated = update_pin(COMPILER, json.loads(latest))
    if updated:
        print(updated)
    else:
        print("No newer Blood release.", file=sys.stderr)
