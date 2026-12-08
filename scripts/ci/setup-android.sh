#!/usr/bin/env bash
set -euo pipefail

sdk="${ANDROID_HOME:-$RUNNER_TEMP/android-sdk}"
sdk_manager="$sdk/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$sdk_manager" ]]; then
  sdk="$RUNNER_TEMP/android-sdk"
  archive="$RUNNER_TEMP/android-cmdline-tools.zip"
  curl --fail --silent --show-error --location --retry 3 \
    https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip -o "$archive"
  echo "7ec965280a073311c339e571cd5de778b9975026cfcbe79f2b1cdcb1e15317ee  $archive" | sha256sum --check
  unzip -q "$archive" -d "$sdk"
  sdk_manager="$sdk/cmdline-tools/bin/sdkmanager"
  "$sdk_manager" --sdk_root="$sdk" --licenses < <(yes) >/dev/null
fi
echo "ANDROID_HOME=$sdk" >> "$GITHUB_ENV"
echo "ANDROID_SDK_ROOT=$sdk" >> "$GITHUB_ENV"
"$sdk_manager" --sdk_root="$sdk" --install \
  'platforms;android-36' 'build-tools;35.0.0' 'build-tools;36.0.0' 'ndk;28.2.13676358' 'cmake;3.22.1'
