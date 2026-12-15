#!/system/bin/sh
# Non-blocking late_start stage. Never change kernel, SELinux or device-node policy.
MODDIR=${0%/*}
umask 077
cd "$MODDIR" || exit 1
[ ! -e disable ] && [ ! -e remove ] || exit 0
added_session=0
added_broker=0
fail() {
    printf '%s\n' "$1" > status
    : > disable
    sync
    # Only undo our own insertions. Never force an unload of a device in use.
    if [ "$added_broker" = 1 ]; then rmmod amcp_broker || exit 1; fi
    if [ "$added_session" = 1 ]; then rmmod amcp_session || exit 1; fi
    exit 1
}
[ ! -e pending ] || fail interrupted
i=0
while [ "$(getprop sys.boot_completed)" != 1 ]; do
    [ "$i" -lt 180 ] || fail boot_timeout
    sleep 2
    i=$((i+1))
done
[ ! -e disable ] && [ ! -e remove ] || exit 0
[ -f "$MODDIR/pair.sh" ] && [ -r "$MODDIR/pair.sh" ] && [ ! -L "$MODDIR/pair.sh" ] || fail missing_selector
. "$MODDIR/pair.sh" || fail missing_selector
amcp_select "$MODDIR" || fail incompatible_or_damaged
if [ -e /sys/module/amcp_session ] || [ -e /sys/module/amcp_broker ]; then
    [ -e /sys/module/amcp_session ] && [ -e /sys/module/amcp_broker ] || fail partial_pair
    "$MODDIR/amcp-bridge" --ping || fail existing_abi_error
    printf 'already_loaded %s\n' "$AMCP_KEY" > status || fail state_error
    exit 0
fi
[ "$(cat /proc/sys/kernel/modules_disabled)" = 0 ] || fail loading_disabled
: > pending || fail state_error
sync
insmod "$AMCP_DIR/amcp_session.ko" || fail session_refused
added_session=1
insmod "$AMCP_DIR/amcp_broker.ko" || fail broker_refused
added_broker=1
i=0
while [ ! -c /dev/amcp_broker ]; do
    [ "$i" -lt 5 ] || fail missing_device
    sleep 1
    i=$((i+1))
done
"$MODDIR/amcp-bridge" --ping || fail abi_error
printf 'ready %s\n' "$AMCP_KEY" > status || fail state_error
rm -f pending || fail state_error
sync
