#!/usr/bin/env bash
# Run only on debug APKs. Do not create or distribute a test release manifest.
set -euo pipefail
apk="${1:?Provide the debug APK path}"
tools="$ANDROID_HOME/build-tools/36.0.0"
out="${2:?Provide a report directory}"
mkdir -p "$out"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
"$tools/apksigner" verify --verbose --print-certs "$apk" > "$out/debug-signature.txt"
"$tools/aapt" dump badging "$apk" > "$out/apk-metadata.txt"
grep -F "package: name='io.github.mtzallqmy.agentstudio'" "$out/apk-metadata.txt"
grep -Fx "sdkVersion:'28'" "$out/apk-metadata.txt"
grep -Fx "native-code: 'arm64-v8a'" "$out/apk-metadata.txt"

# Corrupt a disposable copy and require both verification mechanisms to reject it.
python3 - "$apk" "$work/tampered.apk" <<'PY'
import sys
from pathlib import Path
payload = bytearray(Path(sys.argv[1]).read_bytes())
payload[len(payload) // 2] ^= 1
Path(sys.argv[2]).write_bytes(payload)
PY
if "$tools/apksigner" verify "$work/tampered.apk" >/dev/null 2>&1; then
    echo "Unexpectedly accepted corrupt APK" >&2
    exit 1
fi
digest="$(sha256sum "$apk" | cut -d' ' -f1)"
[[ "$(sha256sum "$work/tampered.apk" | cut -d' ' -f1)" != "$digest" ]]
echo "Corrupt APK rejected"
sha256sum "$apk" > "$out/app-online-debug.apk.sha256"
signer="$(awk -F ': ' '/Signer #1 certificate SHA-256 digest:/ {print $2}' "$out/debug-signature.txt")"
[[ "$signer" =~ ^[a-fA-F0-9]{64}$ ]]
printf '::notice title=Debug APK SHA-256::%s\n' "$digest"
printf '::notice title=Debug signer SHA-256::%s\n' "$signer"
