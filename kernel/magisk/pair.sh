# Only allow fixed, packaged names. No paths or shell input from the app.
amcp_select() {
    [ "$(uname -m)" = aarch64 ] || return 1
    release=$(uname -r) || return 1
    case "$release" in ''|*[!a-zA-Z0-9._+-]*) return 1 ;; esac
    pages=$(/system/bin/getconf PAGE_SIZE) || return 1
    case "$pages" in 4096|16384|65536) ;; *) return 1 ;; esac
    kmi=$(printf '%s\n' "$release" | sed -nE 's/^([0-9]+\.[0-9]+)\.[0-9]+(-(4|16|64)k)?-(android[0-9]+)-([0-9]+)([+]|[-+][a-zA-Z0-9._+-]+)?$/\1-\4-\5/p')
    [ -n "$kmi" ] || return 1
    case "$release" in
        *-4k-android*) [ "$pages" = 4096 ] || return 1 ;;
        *-16k-android*) [ "$pages" = 16384 ] || return 1 ;;
        *-64k-android*) [ "$pages" = 65536 ] || return 1 ;;
    esac
    AMCP_KEY="$kmi/arm64-$pages"
    AMCP_DIR="$1/amcp-kernel/1/$AMCP_KEY"
    for dir in "$1/amcp-kernel" "$1/amcp-kernel/1" "$1/amcp-kernel/1/$kmi" "$AMCP_DIR"; do
        [ -d "$dir" ] && [ ! -L "$dir" ] || return 1
    done
    (
        cd "$1" || exit 1
        [ -f amcp-bridge ] && [ -x amcp-bridge ] && [ ! -L amcp-bridge ] || exit 1
        [ -f amcp-bridge.sha256 ] && [ ! -L amcp-bridge.sha256 ] || exit 1
        [ "$(wc -c <amcp-bridge.sha256)" -eq 65 ] || exit 1
        bridge=$(sed -n '1p' amcp-bridge.sha256)
        [ "${#bridge}" -eq 64 ] || exit 1
        case "$bridge" in *[!0-9a-f]*) exit 1 ;; esac
        printf '%s  amcp-bridge\n' "$bridge" | sha256sum -c - >/dev/null
    ) || return 1
    (
        cd "$AMCP_DIR" || exit 1
        [ -f sha256 ] && [ ! -L sha256 ] || exit 1
        [ "$(wc -c <sha256)" -eq 130 ] || exit 1
        first=$(sed -n '1p' sha256)
        second=$(sed -n '2p' sha256)
        [ "${#first}" -eq 64 ] && [ "${#second}" -eq 64 ] || exit 1
        case "$first$second" in *[!0-9a-f]*) exit 1 ;; esac
        for image in amcp_session.ko amcp_broker.ko; do
            [ -f "$image" ] && [ ! -L "$image" ] || exit 1
        done
        printf '%s  amcp_session.ko\n%s  amcp_broker.ko\n' "$first" "$second" | sha256sum -c - >/dev/null
    )
}
