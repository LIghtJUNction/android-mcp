#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d=$(mktemp -d)
trap 'rm -rf -- "$d"' EXIT
mkdir -p "$d/root/dev" "$d/src"
cp Makefile amcp*.{c,h} "$d/src"
kernel=${AMCP_VM_KERNEL:-"/usr/lib/modules/$(uname -r)"}
if [[ -r /dev/kvm && -w /dev/kvm ]]; then
    accel=(-accel kvm -cpu host)
else
    accel=(-accel tcg -cpu max)
fi
make -s -j2 -C "$kernel/build" M="$d/src" modules
cp "$d/src/"*.ko "$d/root/"
gcc -O2 -Wall -Werror -static -I. tests/event-guest.c -o "$d/root/init"
gcc -O2 -Wall -Werror -static -I. magisk/bridge.c -o "$d/root/bridge"
(cd "$d/root";find . -print0 | cpio --null -o --format=newc > "$d/init.cpio")
timeout 90s qemu-system-x86_64 "${accel[@]}" -smp 1 -m 384 -nodefaults -no-reboot -nographic -nic none -serial stdio \
    -kernel "$kernel/vmlinuz" -initrd "$d/init.cpio" -append "console=ttyS0 quiet panic=1 rdinit=/init" | tee "$d/serial"
for phase in STATUS TRANSITIONS EVENTS; do
    grep -q "AMCP_VM_${phase}_PASS" "$d/serial"
done
