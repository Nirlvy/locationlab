import unittest

from scripts.release_metadata import APP, versions


def manifest(package=APP, version="0.3.3", code=22):
    return f"package: name='{package}' versionCode='{code}' versionName='{version}'"


class ReleaseMetadataTest(unittest.TestCase):
    app = manifest()
    probe = manifest(APP + ".probe", "0.2.1", 6)

    def test_receiver_has_an_independent_version(self):
        self.assertEqual(versions(self.app, self.probe, "refs/tags/v0.3.3"), ("0.3.3", "0.2.1"))

    def test_manual_check_uses_the_apk_versions(self):
        self.assertEqual(versions(self.app, self.probe, "refs/heads/main"), ("0.3.3", "0.2.1"))

    def test_wrong_ref_cannot_release(self):
        for ref in ("refs/tags/v0.3.4", "refs/heads/v0.3.3", "refs/tags/v0.3.3-rc1", ""):
            with self.subTest(ref=ref), self.assertRaises(ValueError):
                versions(self.app, self.probe, ref)

    def test_wrong_package_or_swapped_apks_fail(self):
        with self.assertRaises(ValueError):
            versions(self.probe, self.app, "refs/heads/main")
        with self.assertRaises(ValueError):
            versions(self.app, manifest(APP + ".probe.global"), "refs/heads/main")

    def test_invalid_metadata_cannot_set_workflow_outputs(self):
        for data in ("", manifest(code=0), manifest(version="1"), manifest(version="01.2.3"),
                     manifest(version="0.3.3\nprobe=1.2.3"), manifest(version="../../test")):
            with self.subTest(data=data), self.assertRaises(ValueError):
                versions(data, self.probe, "refs/heads/main")


if __name__ == "__main__":
    unittest.main()
