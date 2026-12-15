#!/usr/bin/env bash
# Run the module's installer and service against private files, never a host kernel.
set -euo pipefail
umask 077
src=${1:-"$(dirname "$0")/../magisk"}
root=$(mktemp -d)
trap 'rm -rf -- "$root"' EXIT
root=$(cd "$root" && pwd -P)
mod=$root/module
mkdir "$mod" "$root/bin"
# No system management commands are reachable through the guest PATH.
for cmd in cat sed wc sha256sum rm; do ln -s "$(command -v "$cmd")" "$root/bin/$cmd"; done
for script in pair.sh service.sh customize.sh; do
    sed -e 's|/system/bin/getconf|mock_getconf|g' \
        -e 's|/sys/module/|"$FAKE"/|g' \
        -e 's|/proc/sys/kernel/modules_disabled|"$FAKE"/modules_disabled|g' \
        -e 's|-c /dev/amcp_broker|-f "$FAKE"/node|g' \
        "$src/$script" > "$mod/$script"
done
if grep -En '/(proc|sys|system|dev|data)/' "$mod"/*.sh | grep -vE ':(#!/system/bin/sh|.*>/dev/null)$'; then
    echo 'Unmocked absolute path in boot script' >&2
    exit 1
fi
cat > "$root/mocks" <<'MOCK'
uname() { case "$1" in -m) echo "$MACHINE";; -r) echo "$RELEASE";; *) exit 90;; esac; }
mock_getconf() { [ "$1" = PAGE_SIZE ] && echo "$PAGES"; }
ticks=0
getprop() { [ "$1" = sys.boot_completed ] && [ "$ticks" -ge "$DELAY" ] && echo 1 || echo 0; }
sleep() {
    ticks=$((ticks+1))
    [ "$FAIL" != mid_disable ] || : > "$MODPATH/disable"
    [ "$ticks" -le 200 ] || exit 91
}
sync() { [ ! -e "$MODPATH/pending" ] || : > "$FAKE/flushed"; }
insmod() {
    [ -f "$MODPATH/pending" ] && [ -f "$FAKE/flushed" ] && [ "$ticks" -ge "$DELAY" ] || exit 92
    [ "$#" = 1 ] && [ "$1" = "$MODPATH/amcp-kernel/1/$KEY/${1##*/}" ] || exit 93
    case "${1##*/}" in
        amcp_session.ko) part=session ;;
        amcp_broker.ko) part=broker ;;
        *) exit 94 ;;
    esac
    echo "$part" >> "$FAKE/events"
    [ "$FAIL" != "$part" ] || return 1
    : > "$FAKE/amcp_$part"
    if [ "$part" = broker ] && [ "$FAIL" != missing_device ]; then : > "$FAKE/node"; fi
}
rmmod() {
    [ "$#" = 1 ] && [ -e "$FAKE/$1" ] || exit 96
    case "$1" in
        amcp_broker) echo unload_broker >> "$FAKE/events"; rm -f "$FAKE/node" ;;
        amcp_session) [ ! -e "$FAKE/amcp_broker" ] || exit 97; echo unload_session >> "$FAKE/events" ;;
        *) exit 98 ;;
    esac
    rm "$FAKE/$1"
}
abort() { echo "$*" >&2; exit 7; }
set_perm() { :; }
set_perm_recursive() { :; }
ui_print() { echo "$*"; }
. "$0"
MOCK
cat > "$root/test-bridge" <<'MOCK'
#!/bin/sh
[ "$#" = 1 ] && [ "$1" = --ping ] || exit 95
echo ping >> "$FAKE/events"
[ "$FAIL" != ping ]
MOCK
chmod 700 "$root/test-bridge"
run_mock() {
    env -i PATH="$root/bin" MODPATH="$mod" FAKE="$root" KEY="$key" \
        MACHINE="$machine" RELEASE="$release" PAGES="$pages" FAIL="$fault" \
        DELAY="$delay" ARCH="$arch" API="$api" /bin/sh -c '. "$FAKE/mocks"' "$mod/$1"
}
reset_case() {
    machine=aarch64 release=5.10.200-android12-9-test pages=4096
    arch=arm64 api=31 delay=0 fault=
    key=5.10-android12-9/arm64-4096
    pair="$mod/amcp-kernel/1/$key"
    rm -rf "$mod/amcp-kernel"
    rm -f "$mod/amcp-bridge" "$mod/amcp-bridge.sha256"
    cp "$root/test-bridge" "$mod/amcp-bridge"
    sha256sum "$mod/amcp-bridge" | cut -d' ' -f1 > "$mod/amcp-bridge.sha256"
    rm -f "$mod"/{disable,remove,pending,status} "$root"/{node,amcp_broker,amcp_session,flushed}
    : > "$root/events"
    echo 0 > "$root/modules_disabled"
    images
}
images() {
    pair="$mod/amcp-kernel/1/$key"
    mkdir -p "$pair"
    (cd "$pair"
     printf 'test-session %s' "$key" > amcp_session.ko
     printf 'test-broker %s' "$key" > amcp_broker.ko
     sha256sum amcp_session.ko amcp_broker.ko | cut -d' ' -f1 > sha256)
}
die() { echo "FAIL $case_name: $*" >&2; cat "$root/out" >&2; exit 1; }
checks=0
install_check() {
    local rc=0
    run_mock customize.sh > "$root/out" 2>&1 || rc=$?
    [[ "$rc" == "$1" && ! -s "$root/events" ]] || die "installer returned $rc"
    if (( rc == 0 )); then grep -Fq "$key" "$root/out" || die 'wrong install target'; fi
    checks=$((checks+1))
}
boot() {
    local rc=0 status='' events
    : > "$root/events"
    run_mock service.sh > "$root/out" 2>&1 || rc=$?
    if [[ -f "$mod/status" ]]; then status=$(<"$mod/status"); fi
    events=$(paste -sd' ' "$root/events")
    [[ "$rc" == "$1" && "$status" == "$2" && "$events" == "$3" ]] ||
        die "rc=$rc status=[$status] calls=[$events]"
    if (( rc != 0 )); then [[ -f "$mod/disable" ]] || die 'fault did not disable module'; fi
    if [[ "$status" == ready* ]]; then [[ ! -e "$mod/pending" ]] || die 'pending after success'; fi
    checks=$((checks+1))
}

case_name=normal; reset_case; install_check 0
delay=3; boot 0 "ready $key" 'session broker ping'
case_name=soft_restart; boot 0 "already_loaded $key" ping
fault=ping; boot 1 existing_abi_error ping
for pages_k in 4 16 64; do
    case_name="pages_$pages_k"; reset_case
    pages=$((pages_k*1024)); release="6.12.38-${pages_k}k-android16-5+g123"
    key="6.12-android16-5/arm64-$pages"; images
    install_check 0; boot 0 "ready $key" 'session broker ping'
done
for case_name in arch api; do
    reset_case
    if [[ "$case_name" == arch ]]; then arch=x86; else api=30; fi
    install_check 7
done
for case_name in bad_arch generation non_gki bad_size page_conflict multiline missing digest corrupt symlink \
        digest_link directory_link bridge_missing bridge_hash bridge_corrupt bridge_link; do
    reset_case
    case "$case_name" in
        bad_arch) machine=x86_64 ;;
        generation) release=5.10.236-android12-8 ;;
        non_gki) release=5.10.236-custom ;;
        bad_size) pages=8192 ;;
        page_conflict) release=5.10.236-16k-android12-9 ;;
        multiline) release="invalid"$'\n'"$release" ;;
        missing) rm "$pair/amcp_session.ko" ;;
        digest_link) mv "$pair/sha256" "$root/hash"; ln -s "$root/hash" "$pair/sha256" ;;
        directory_link) mv "$pair" "$root/staged"; ln -s "$root/staged" "$pair" ;;
        bridge_missing) rm "$mod/amcp-bridge" ;;
        bridge_hash) rm "$mod/amcp-bridge.sha256" ;;
        bridge_corrupt) printf x >> "$mod/amcp-bridge" ;;
        bridge_link) rm "$mod/amcp-bridge"; ln -s "$root/test-bridge" "$mod/amcp-bridge" ;;
        digest) sed -i '1s/^./Z/' "$pair/sha256" ;;
        corrupt) echo extra >> "$pair/amcp_broker.ko" ;;
        symlink) mv "$pair/amcp_broker.ko" "$root/other"; ln -s "$root/other" "$pair/amcp_broker.ko" ;;
    esac
    install_check 7; boot 1 incompatible_or_damaged ''
done
for case_name in disable remove; do reset_case; : > "$mod/$case_name"; boot 0 '' ''; done
case_name=disabled_while_waiting; reset_case; delay=2; fault=mid_disable; boot 0 '' ''
case_name=timeout; reset_case; delay=181; boot 1 boot_timeout ''
case_name=interrupted; reset_case; : > "$mod/pending"; boot 1 interrupted ''
case_name=partial; reset_case; : > "$root/amcp_session"; boot 1 partial_pair ''
case_name=policy; reset_case; echo 1 > "$root/modules_disabled"; boot 1 loading_disabled ''
case_name=session; reset_case; fault=session; boot 1 session_refused session
case_name=broker; reset_case; fault=broker; boot 1 broker_refused 'session broker unload_session'
case_name=node; reset_case; fault=missing_device; boot 1 missing_device 'session broker unload_broker unload_session'
case_name=handshake; reset_case; fault=ping; boot 1 abi_error 'session broker ping unload_broker unload_session'
[[ -f "$mod/pending" ]] || die 'missing failure marker'
boot 0 abi_error ''
case_name=missing_selector; reset_case
rm "$mod/pair.sh"
install_check 7
boot 1 missing_selector ''
echo "Boot and installation checks passed ($checks)"
