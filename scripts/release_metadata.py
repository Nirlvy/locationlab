"""Read the two APK manifests and bind a release tag to the controller's version."""
import argparse
from pathlib import Path
import re
import subprocess

APP = "dev.nirlvy.locationlab"
VERSION = re.compile(r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)")


def apk_version(badging, package):
    fields = re.search(
        r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']*)'",
        badging, re.MULTILINE,
    )
    if not fields or fields[1] != package or int(fields[2]) < 1:
        raise ValueError(f"Expected a release APK for {package} with a positive version code")
    if not VERSION.fullmatch(fields[3]):
        raise ValueError(f"Expected a three-part numeric version for {package}")
    return fields[3]


def versions(app, probe, ref):
    version = apk_version(app, APP)
    other = apk_version(probe, APP + ".probe")
    # main derives its tag from the APK. An explicit tag must already match.
    if ref not in ("refs/heads/main", f"refs/tags/v{version}"):
        raise ValueError(f"Expected refs/tags/v{version} for this APK, got {ref!r}")
    return version, other


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ref", required=True)
    parser.add_argument("--aapt2", type=Path, required=True)
    parser.add_argument("app", type=Path)
    parser.add_argument("probe", type=Path)
    args = parser.parse_args()

    def badging(apk):
        return subprocess.check_output(
            [args.aapt2, "dump", "badging", apk], encoding="utf-8", errors="replace",
        )

    app, probe = versions(badging(args.app), badging(args.probe), args.ref)
    print(f"app={app}")
    print(f"probe={probe}")


if __name__ == "__main__":
    main()
