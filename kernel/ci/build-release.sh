#!/usr/bin/env bash
# Build only external modules against the published android12-5.10-2025-05_r1
# headers and version checksums. Never boot or load a module on the runner.
set -euo pipefail
umask 077
ci=$(cd "$(dirname "$0")" && pwd)
src=$(dirname "$ci")
out=$(realpath -m "${1:?new output directory}")
source_id=${GITHUB_SHA:?source commit}
version=$(sed -n 's/^version=//p' "$src/magisk/module.prop")
[[ "$source_id" =~ ^[0-9a-f]{40}$ && "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
if [[ ${GITHUB_REF:-} == refs/tags/* && "$GITHUB_REF" != "refs/tags/kernel-v$version" ]]; then
    echo "Kernel tag must match module.prop version $version" >&2
    exit 2
fi
[[ ! -e "$out" ]] || { echo "Output directory already exists" >&2; exit 2; }
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
release=5.10.236-android12-9-00014-gb97c62c4e7d1-ab13436420
commit=b97c62c4e7d1e80fb6a2cb0cb381f03bbcd26a4e
target=android12-5.10
pair=$work/inputs/$target
export ARCH=arm64 LLVM=1 LLVM_IAS=1 CROSS_COMPILE=aarch64-linux-gnu- LC_ALL=C
# Kbuild derives CFI symbol addresses from disassembly. A partial NDK must
# not fall through to a different objdump or readelf on the runner's PATH.
: "${GKI_LLVM:?NDK r23 LLVM bin directory}"
for tool in clang ld.lld llvm-ar llvm-nm llvm-objcopy llvm-objdump llvm-readelf llvm-strip; do
    [[ -x "$GKI_LLVM/$tool" ]] || { echo "Incomplete NDK r23 LLVM directory, missing $tool" >&2; exit 2; }
done
export PATH="$GKI_LLVM:$PATH"
# ld.lld hashes debug paths before llvm-strip removes them. Compile release
# modules without DWARF so build IDs are stable across temporary directories.
export KCFLAGS=-g0
export M=$work/modules
mkdir -p "$pair" "$M" "$work/downloads" "$work/dist"
cp "$src"/{Makefile,amcp_session.c,amcp_broker.c,amcp_internal.h,amcp_uapi.h} "$M/"
clang --version | grep -F 'Android (7284624, based on r416183b) clang version 12.0.5'

# An offline cache may supply the same inputs. Both paths verify identical pins.
fetch() {
    local cache=$1 base=$2 pins=$3 file
    local -a args=()
    while read -r _ file; do
        if [[ -n "$cache" ]]; then
            install -Dm600 "$cache/$file" "$file"
        else
            args+=(-o "$file" "$base/$file")
        fi
    done < "$pins"
    if (( ${#args[@]} )); then
        curl --proto '=https' -fsSL --create-dirs --parallel --parallel-max 5 \
             --retry 4 --max-time 120 --max-filesize 18000000 "${args[@]}"
    fi
    sha256sum --quiet -c "$pins"
}
cd "$work/downloads"
fetch "${GKI_INPUTS:-}" https://ci.android.com/builds/submitted/13436420/kernel_aarch64/latest/raw "$ci/gki.sha256"
cp manifest_13436420.xml "$pair/manifest.xml"
tar -xzf kernel-headers.tar.gz --no-same-owner
cd kernel-headers
fetch "${KBUILD_SOURCE:-}" "https://raw.githubusercontent.com/aosp-mirror/kernel_common/$commit" "$ci/kbuild.sha256"
chmod +x scripts/*.sh scripts/*.pl scripts/setlocalversion
cp ../vmlinux.symvers Module.symvers
grep -Fx "#define UTS_RELEASE \"$release\"" include/generated/utsrelease.h

# The header archive has generated configuration headers, but not the matching
# make fragment or host tools. Preserve built-ins and modular options separately.
python3 - <<'PY'
from pathlib import Path
import re
cfg = Path("include/config")
headers = Path("include/generated")
values = re.findall(r"^#define (CONFIG_\w+) (.+)$", (headers / "autoconf.h").read_text(), re.M)
with (cfg / "auto.conf").open("w") as f:
    for key, value in values:
        if value == "1":
            if key.endswith("_MODULE") and key != "CONFIG_MODULE_SIG_MODULE":
                key, value = key[:-7], "m"
            else:
                value = "y"
        print(f"{key}={value}", file=f)
(cfg / "kernel.release").write_text((headers / "utsrelease.h").read_text().split('"')[1]+"\n")
PY
cat > external.mk <<'MAKE'
.PHONY: amcp-prepare
amcp-prepare:
	$(Q)$(MAKE) $(build)=scripts/basic
	$(Q)$(MAKE) $(build)=scripts/mod
	$(Q)$(MAKE) $(build)=scripts/genksyms
	$(Q)$(MAKE) $(build)=scripts scripts/module.lds
MAKE
make -j"$(nproc)" -f Makefile -f external.mk M="$M" amcp-prepare
make -j"$(nproc)" M="$M" modules
cp "$M"/{amcp_session,amcp_broker}.ko "$pair/"
llvm-strip --strip-debug "$pair"/*.ko
python3 -B "$ci/verify-gki.py" "$target" "$pair" "$commit" "$source_id"
(cd "$pair"; sha256sum amcp_session.ko amcp_broker.ko manifest.xml metadata.json > SHA256SUMS)
zip=Android-MCP-Kernel-$version-$target-arm64.zip
bash "$src/magisk/package.sh" "$work/inputs" "$work/dist/$zip" "$source_id"
python3 -B "$ci/check-release.py" "$work" "$zip" "$release"
(cd "$work/dist"; sha256sum "$zip" metadata.json > SHA256SUMS; sha256sum -c SHA256SUMS)
mkdir -p "$(dirname "$out")"
mv -T "$work/dist" "$out"
