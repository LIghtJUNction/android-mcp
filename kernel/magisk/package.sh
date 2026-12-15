#!/usr/bin/env bash
# Build a manager-installable ZIP from the same verified CI outputs as the APK.
set -euo pipefail
umask 077
export LC_ALL=C TZ=UTC
base=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android31-clang"
[[ -x "$cc" ]] || { echo 'Set ANDROID_NDK_HOME to an Android NDK' >&2; exit 2; }
inputs=${1:?GKI artifact directory}
output=$(realpath -m "${2:?output zip}")
source=${3:?source commit}
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$(dirname "$output")"
python3 -B "$base/../bundle/pack.py" "$inputs" "$stage" --source "$source"
version=$(sed -n 's/^version=//p' "$base/module.prop")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo 'Invalid release version' >&2; exit 2; }
for image in "$stage"/amcp-kernel/1/*/*/*.ko; do
    [[ "$(modinfo -F version "$image")" == "$version" ]] ||
        { echo 'Kernel module and installer versions must match' >&2; exit 2; }
done
"$cc" -Os -Wall -Wextra -Werror -fPIE -pie -Wl,-z,max-page-size=16384,-z,relro,-z,now -s \
    -I"$base/.." "$base/bridge.c" -o "$stage/amcp-bridge"
cp "$base"/{module.prop,customize.sh,service.sh,pair.sh,skip_mount} "$stage/"
chmod 700 "$stage"/{amcp-bridge,service.sh}
printf "1\n" > "$stage/events-v1"
(
    cd "$stage"
    sha256sum amcp-bridge | cut -d' ' -f1 > amcp-bridge.sha256
    # Preserve executable modes but not the runner's timestamps or zip extras.
    find . -type f -exec touch -d '@315532800' {} +
    find amcp-kernel amcp-bridge amcp-bridge.sha256 customize.sh events-v1 \
        module.prop pair.sh service.sh skip_mount -type f | sort > .files
    zip -q -X module.zip -@ < .files
)
unzip -tq "$stage/module.zip"
mv "$stage/module.zip" "$output"
sha256sum "$output"
