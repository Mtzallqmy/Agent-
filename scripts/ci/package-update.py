"""Create the release checksum and update manifest from verified APK metadata."""

import hashlib
import json
from pathlib import Path
import re
import sys


def package_update(repository: str, apk: Path, metadata: Path) -> None:
    if not re.fullmatch(r"[A-Za-z0-9-]+/[A-Za-z0-9_.-]+", repository):
        raise ValueError("Invalid GitHub repository name")

    badging = metadata.read_text(encoding="utf-8")
    package = re.search(
        r"^package: name='io\.github\.mtzallqmy\.agentstudio' versionCode='([1-9][0-9]*)' versionName='([0-9]+\.[0-9]+\.[0-9]+)'",
        badging,
        re.MULTILINE,
    )
    if not package or "sdkVersion:'28'" not in badging.splitlines() or "native-code: 'arm64-v8a'" not in badging.splitlines():
        raise ValueError("Unexpected Agent Studio package, version, minimum SDK, or ABI")

    with apk.open("rb") as stream:
        checksum = hashlib.file_digest(stream, "sha256").hexdigest()
    apk.with_suffix(".apk.sha256").write_text(f"{checksum}  {apk.name}\n", encoding="utf-8")
    version_code, version = package.groups()
    update = {
        "versionCode": int(version_code),
        "versionName": version,
        "artifacts": {
            "online": {
                "url": f"https://github.com/{repository}/releases/download/v{version}/{apk.name}",
                "sha256": checksum,
                "sizeBytes": apk.stat().st_size,
            },
        },
    }
    (apk.parent / "agent-studio-update.json").write_text(
        json.dumps(update, indent=2) + "\n",
        encoding="utf-8",
    )


if __name__ == "__main__":
    package_update(sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]))
