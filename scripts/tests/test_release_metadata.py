import unittest

from scripts.release_metadata import APP, release_version


def manifest(package=APP, version="0.3.3", code=22):
    return f"package: name='{package}' versionCode='{code}' versionName='{version}'"


class ReleaseMetadataTest(unittest.TestCase):
    app = manifest()

    def test_version_is_derived_from_one_release_apk(self):
        for ref in ("refs/heads/main", "refs/tags/v0.3.3"):
            self.assertEqual(release_version(self.app, ref), "0.3.3")

    def test_wrong_ref_cannot_release(self):
        for ref in ("refs/tags/v0.3.4", "refs/heads/v0.3.3", "refs/tags/v0.3.3-rc1", ""):
            with self.subTest(ref=ref), self.assertRaises(ValueError):
                release_version(self.app, ref)

    def test_legacy_package_probe_and_debuggable_fail(self):
        for badging in (manifest("dev.nirlvy.locationlab"), manifest("com.nirlvy.locationlab"),
                        manifest(APP + ".probe"),
                        self.app + "\napplication-debuggable\n"):
            with self.subTest(badging=badging), self.assertRaises(ValueError):
                release_version(badging, "refs/heads/main")

    def test_invalid_metadata_cannot_set_workflow_outputs(self):
        for data in ("", manifest(code=0), manifest(version="1"), manifest(version="01.2.3"),
                     manifest(version="0.3.3\nprobe=1.2.3"), manifest(version="../../test")):
            with self.subTest(data=data), self.assertRaises(ValueError):
                release_version(data, "refs/heads/main")


if __name__ == "__main__":
    unittest.main()
