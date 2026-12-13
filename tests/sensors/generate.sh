#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
root=app/src/main/aidl
"${ANDROID_HOME:?}/build-tools/35.0.0/aidl" --lang=java --min_sdk_version=31 \
    -p "$ANDROID_HOME/platforms/android-36/framework.aidl" -I "$root" -o "$1" \
    "$root"/android/companion/virtualcamera/*.aidl
