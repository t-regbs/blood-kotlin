"""Upload a signed Gradle centralBundle once, or resume checking a Portal deployment."""

import base64
import http.client
import io
import json
import os
import re
import sys
import time
import uuid
from pathlib import Path
from zipfile import ZipFile

GROUP = "com.timiaregbesola.blood"
ANDROID = GROUP + ".android"
PUBLICATIONS = {
    (ANDROID, "blood-android-gradle-plugin"): (".pom", ".module", ".jar", "-sources.jar", "-javadoc.jar"),
    (ANDROID, ANDROID + ".gradle.plugin"): (".pom",),
    (GROUP, GROUP + ".gradle.plugin"): (".pom",),
}


def check_bundle(data, version):
    files = {
        f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}{suffix}{sidecar}"
        for (group, artifact), suffixes in PUBLICATIONS.items()
        for suffix in suffixes
        for sidecar in ("", ".asc", ".md5", ".sha1", ".sha256", ".sha512")
    }
    with ZipFile(io.BytesIO(data)) as archive:
        entries = [entry for entry in archive.infolist() if not entry.is_dir()]
        if (len(entries) != len(files) or {entry.filename for entry in entries} != files
                or any(not entry.file_size for entry in entries) or archive.testzip()):
            raise ValueError(f"Expected a signed Blood Kotlin {version} bundle with both plugin markers")


def post(endpoint, token, body=b"", content_type="application/json"):
    connection = http.client.HTTPSConnection("central.sonatype.com", timeout=90)
    try:
        connection.request("POST", "/api/v1/publisher/" + endpoint, body, {
            "User-Agent": "blood-kotlin-publisher/1.0 (+https://github.com/t-regbs/blood-kotlin)",
            "Authorization": f"Bearer {token}", "Content-Type": content_type,
        })
        response = connection.getresponse()
        if response.status == 429 or response.status >= 500:
            raise ConnectionError(f"Central returned HTTP {response.status}")
        if not 200 <= response.status < 300:
            raise RuntimeError(f"Central returned HTTP {response.status}. Check the Portal before retrying.")
        return response.read().decode()
    finally:
        connection.close()


def upload(bundle, version, token):
    data = bundle.read_bytes()
    check_bundle(data, version)
    boundary = uuid.uuid4().hex
    header = (
        f'--{boundary}\r\n'
        f'Content-Disposition: form-data; name="bundle"; filename="blood-kotlin-{version}.zip"\r\n'
        'Content-Type: application/octet-stream\r\n\r\n'
    )
    body = header.encode() + data + f"\r\n--{boundary}--\r\n".encode()
    try:
        return post(f"upload?publishingType=AUTOMATIC&name=blood-kotlin-{version}", token,
                    body, f"multipart/form-data; boundary={boundary}").strip()
    except (OSError, http.client.HTTPException) as error:
        raise RuntimeError("Upload outcome unknown. Check Central Portal before retrying.") from error


def publish(version, bundle):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Expected a release version X.Y.Z")
    username, password = os.getenv("CENTRAL_USERNAME"), os.getenv("CENTRAL_PASSWORD")
    if not username or not password:
        raise ValueError("Set CENTRAL_USERNAME and CENTRAL_PASSWORD from a Central Portal user token")
    token = base64.b64encode(f"{username}:{password}".encode()).decode()
    # An interrupted request might already have published immutable coordinates.
    deployment = os.getenv("CENTRAL_DEPLOYMENT_ID") or upload(bundle, version, token)
    deployment = str(uuid.UUID(deployment))
    message = f"Central deployment for Blood Kotlin {version} is `{deployment}`."
    print(message, flush=True)
    if summary := os.getenv("GITHUB_STEP_SUMMARY"):
        with open(summary, "a") as output:
            print(message, file=output)

    expected = {f"pkg:maven/{group}/{artifact}@{version}" for group, artifact in PUBLICATIONS}
    deadline = time.monotonic() + 30 * 60
    while time.monotonic() < deadline:
        try:
            result = json.loads(post(f"status?id={deployment}", token))
        except (OSError, http.client.HTTPException):
            print("Central unavailable. Retrying the status check.", flush=True)
            time.sleep(20)
            continue
        if result.get("deploymentId") != deployment:
            raise ValueError("Central returned a different deployment ID")
        state = result["deploymentState"]
        if state == "PUBLISHED":
            if {purl.partition("?")[0] for purl in result["purls"]} != expected:
                raise ValueError("Published coordinates do not match the expected plugins and version")
            print(f"Published Blood Kotlin {version} on Maven Central.")
            return
        if state not in ("PENDING", "VALIDATING", "VALIDATED", "PUBLISHING"):
            raise RuntimeError("Deployment failed or returned an unknown status. Inspect it in Central Portal.")
        print(f"Central deployment {state}", flush=True)
        time.sleep(20)
    raise TimeoutError("Central publication timed out. Resume using the deployment ID.")


if __name__ == "__main__":
    _, version, bundle = sys.argv
    publish(version, Path(bundle))
