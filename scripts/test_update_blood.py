import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from update_blood import update_pin


def release(version="0.0.10", digest="b" * 64):
    return {
        "tag_name": f"v{version}",
        "draft": False,
        "prerelease": False,
        "immutable": True,
        "assets": [
            {"name": f"blood-{version}-linux-arm64.tar.gz", "digest": "sha256:" + "c" * 64},
            {"name": f"blood-{version}-macos-arm64.tar.gz", "digest": "sha256:" + digest},
        ],
    }


class UpdatePinTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "BloodCompiler.kt"
        self.original = (
            'internal const val BLOOD_VERSION = "0.0.9"\n'
            '// Keep this text and 0.0.9 intact.\n'
            'private const val SHA256 = "' + "a" * 64 + '"\n'
        )
        self.path.write_text(self.original)

    def test_numeric_upgrade_changes_only_the_pin_and_macos_digest(self):
        self.assertEqual(update_pin(self.path, release()), "0.0.10")
        expected = self.original.replace('"0.0.9"', '"0.0.10"').replace("a" * 64, "b" * 64)
        self.assertEqual(self.path.read_text(), expected)
        self.assertIsNone(update_pin(self.path, release()))
        self.assertIsNone(update_pin(self.path, release("0.0.9", "a" * 64)))
        self.assertEqual(self.path.read_text(), expected)

    def test_invalid_release_leaves_the_pin_unchanged(self):
        assets = release()["assets"]
        for invalid in (
            release("0.0.9"),
            release("0.0.10;echo unsafe"),
            release() | {"draft": True},
            release() | {"prerelease": True},
            release() | {"immutable": False},
            release() | {"assets": assets[:1]},
            release() | {"assets": assets + assets[1:]},
            release(digest="z" * 64),
            release(digest="a" * 63),
        ):
            with self.subTest(release=invalid):
                with self.assertRaises(ValueError):
                    update_pin(self.path, invalid)
                self.assertEqual(self.path.read_text(), self.original)


if __name__ == "__main__":
    unittest.main()
