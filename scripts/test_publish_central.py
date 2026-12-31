import base64
import json
import unittest
from contextlib import ExitStack, redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from zipfile import ZipFile

from publish_central import publish


DEPLOYMENT = "12345678-0000-4000-8000-000000000123"
PURLS = [
    "pkg:maven/com.timiaregbesola.blood.android/blood-android-gradle-plugin@0.2.0",
    "pkg:maven/com.timiaregbesola.blood.android/com.timiaregbesola.blood.android.gradle.plugin@0.2.0",
    "pkg:maven/com.timiaregbesola.blood/com.timiaregbesola.blood.gradle.plugin@0.2.0",
]


def status(state, purls=PURLS, deployment=DEPLOYMENT):
    return json.dumps({"deploymentId": deployment, "deploymentState": state, "purls": purls}).encode()


class CentralTest(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        directory = Path(stack.enter_context(TemporaryDirectory()))
        self.bundle = directory / "release.zip"
        self.summary = directory / "summary"
        self.env = stack.enter_context(patch.dict("os.environ", {
            "CENTRAL_USERNAME": "username", "CENTRAL_PASSWORD": "password",
            "GITHUB_STEP_SUMMARY": str(self.summary),
        }, clear=True))
        self.log = stack.enter_context(redirect_stdout(StringIO()))
        stack.enter_context(patch("publish_central.time.sleep"))
        self.http = stack.enter_context(patch("publish_central.http.client.HTTPSConnection")).return_value
        self.response = self.http.getresponse.return_value
        self.response.status = 200

    def write_bundle(self):
        with ZipFile(self.bundle, "w") as archive:
            for purl in PURLS:
                group, artifact = purl.removeprefix("pkg:maven/").split("@")[0].split("/")
                base = f"{group.replace('.', '/')}/{artifact}/0.2.0/{artifact}-0.2.0"
                suffixes = [".pom"]
                if not artifact.endswith(".plugin"):
                    suffixes.extend([".module", ".jar", "-sources.jar", "-javadoc.jar"])
                for suffix in suffixes:
                    for sidecar in ("", ".asc", ".md5", ".sha1", ".sha256", ".sha512"):
                        archive.writestr(base + suffix + sidecar, b"fixture")

    def test_uploads_once_and_waits_for_all_publications(self):
        self.write_bundle()
        self.response.read.side_effect = [
            DEPLOYMENT.encode(), TimeoutError, status("VALIDATED"), status("PUBLISHING"), status("PUBLISHED"),
        ]
        publish("0.2.0", self.bundle)
        upload, *polls = [call.args for call in self.http.request.call_args_list]
        self.assertEqual(upload[0], "POST")
        self.assertIn("upload?publishingType=AUTOMATIC", upload[1])
        self.assertIn(b'name="bundle"', upload[2])
        self.assertIn(self.bundle.read_bytes(), upload[2])
        token = base64.b64encode(b"username:password").decode()
        self.assertEqual(upload[3]["Authorization"], f"Bearer {token}")
        for request in [upload, *polls]:
            self.assertTrue(request[3]["User-Agent"].startswith("blood-kotlin-publisher/"))
        self.assertNotIn(token, self.log.getvalue())
        self.assertEqual([args[1] for args in polls], [f"/api/v1/publisher/status?id={DEPLOYMENT}"] * 4)
        self.assertIn(DEPLOYMENT, self.summary.read_text())

    def test_wrong_version_stops_before_upload(self):
        self.write_bundle()
        with self.assertRaises(ValueError):
            publish("0.2.1", self.bundle)
        self.http.request.assert_not_called()

    def test_interrupted_upload_never_retried(self):
        self.write_bundle()
        self.response.read.side_effect = TimeoutError
        with self.assertRaisesRegex(RuntimeError, "Upload outcome unknown"):
            publish("0.2.0", self.bundle)
        self.http.request.assert_called_once()

    def test_forbidden_upload_stops_without_retrying(self):
        self.write_bundle()
        self.response.status = 403
        with self.assertRaisesRegex(RuntimeError, "HTTP 403"):
            publish("0.2.0", self.bundle)
        self.http.request.assert_called_once()
        self.assertFalse(self.summary.exists())

    def test_resume_stops_after_timeout(self):
        self.env["CENTRAL_DEPLOYMENT_ID"] = DEPLOYMENT
        self.response.read.return_value = status("PENDING")
        with patch("publish_central.time.monotonic", side_effect=[0, 1, 1801]):
            with self.assertRaises(TimeoutError):
                publish("0.2.0", self.bundle)
        self.http.request.assert_called_once()

    def test_resume_never_uploads_and_requires_matching_published_deployment(self):
        self.env["CENTRAL_DEPLOYMENT_ID"] = DEPLOYMENT
        for result in (status("FAILED"), status("PUBLISHED", PURLS[:1]), status("PUBLISHED", deployment="other")):
            self.response.read.return_value = result
            with self.assertRaises((RuntimeError, ValueError)):
                publish("0.2.0", self.bundle)
        self.response.read.return_value = status("PUBLISHED")
        publish("0.2.0", self.bundle)
        for call in self.http.request.call_args_list:
            self.assertEqual(call.args[1], f"/api/v1/publisher/status?id={DEPLOYMENT}")
