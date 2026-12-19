#!/usr/bin/env bash
# Verify the public Linux ARM64 distribution on a disposable ARM64 Linux runner.
set -euo pipefail
[[ "$(uname -m)" == aarch64 ]]
pin="app/src/main/java/com/jarves/mh/runtime/RuntimeInstaller.kt"
pinned="$(awk -F'"' '/const val AGY_MINIMUM_VERSION =/ {print $2}' "$pin")"
pinned_url="$(awk -F'"' '/const val AGY_RELEASE_URL =/ {print $2}' "$pin")"
pinned_sha="$(awk -F'"' '/const val AGY_RELEASE_SHA512 =/ {print $2}' "$pin")"
work="$(mktemp -d)"
export HOME="$work" AGY_CLI_DISABLE_AUTO_UPDATE=true
cd "$work"
curl -fsSL --max-time 30 --retry 2 https://antigravity.google/docs/cli -o docs.html || echo "Google documentation unavailable"
curl -fsSL --max-time 30 --retry 2 https://antigravity.google/cli/install.sh -o install.sh || echo "Google installer metadata unavailable"
grep -oE 'https://[a-z0-9.-]+(\.google|\.run\.app|\.googleapis\.com)/[a-zA-Z0-9._/-]*' install.sh | sort -u | head -20 || true
curl -fsSL --max-time 30 --retry 2 \
  https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/linux_arm64.json -o release.json
version="$(jq -er '.version' release.json)"
url="$(jq -er '.url' release.json)"
digest="$(jq -er '.sha512' release.json)"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
[[ "$url" == "https://storage.googleapis.com/antigravity-public/antigravity-cli/$version-"* ]]
[[ "$url" =~ ^https://storage\.googleapis\.com/antigravity-public/antigravity-cli/[0-9.]+-[0-9]+/linux-arm/cli_linux_arm64\.tar\.gz$ ]]
[[ "$digest" =~ ^[a-fA-F0-9]{128}$ ]]
if [[ "$version" != "$pinned" ]]; then
    echo "::warning::Google publishes $version. Review before changing pin $pinned"
    version="$pinned"
    url="$pinned_url"
    digest="$pinned_sha"
else
    [[ "$url" == "$pinned_url" && "$digest" == "$pinned_sha" ]]
fi
printf 'Official Linux ARM64 %s\n%s\n%s\n' "$version" "$url" "$digest"
curl -fsS --max-time 180 --retry 2 "$url" -o agy.tar.gz
printf '%s  agy.tar.gz\n' "$digest" | sha512sum --check
wc -c agy.tar.gz
printf '::notice title=Verified Google Linux ARM64::%s %s %s %s bytes\n' \
    "$version" "$url" "$digest" "$(stat -c%s agy.tar.gz)"
tar -xOzf agy.tar.gz antigravity > agy
chmod 700 agy
printf "::notice title=Installed CLI bytes::%s\n" "$(stat -c%s agy)"
timeout 20 ./agy --version | tee version.txt
grep -Fx "$version" version.txt
timeout 20 ./agy --help > help.txt 2>&1
grep -Ei 'acp|permission|approv|login|resume|conversation|stream|print|json|trust' help.txt || true
if grep -Eq '^[[:space:]]+acp[[:space:]]' help.txt; then
    timeout 20 ./agy acp --help
fi
# Make non-sensitive verification metadata available from the Checks API too.
flags="$(grep -oE -- '--[a-z][a-z0-9-]*' help.txt | sort -u | xargs || true)"
printf '::notice title=Supported flags::%s\n' "$flags"
if grep -Eq '^[[:space:]]+acp[[:space:]]' help.txt; then
    echo '::notice title=Antigravity ACP::acp subcommand present'
fi
if [[ -s docs.html && -s install.sh ]]; then
    echo '::notice title=Google documentation::Official CLI docs and installer reachable'
fi
if grep -Eq '^[[:space:]]+acp[[:space:]]' help.txt; then
    python3 - <<'PY' || echo '::warning::ACP handshake unavailable without interactive setup'
import json, subprocess, signal
signal.alarm(35)
proc = subprocess.Popen(["./agy", "acp"], stdin=-1, stdout=-1, stderr=subprocess.DEVNULL, text=True)
try:
    print(json.dumps(dict(jsonrpc="2.0", id=1, method="initialize", params=dict(
        protocolVersion=1, clientCapabilities={}, clientInfo={"name":"agent-studio","version":"1"}))),
        file=proc.stdin, flush=True)
    for line in proc.stdout:
        try:
            msg=json.loads(line)
        except ValueError:
            continue
        if msg.get("id") == 1:
            res=msg.get("result", {})
            caps=res.get("agentCapabilities", {})
            print("::notice title=ACP handshake::version=%s load=%s resume=%s error=%s" % (
                res.get("protocolVersion"), bool(caps.get("loadSession")),
                "resume" in caps.get("sessionCapabilities", {}), msg.get("error", {}).get("code")))
            break
finally:
    proc.terminate()
PY
fi
