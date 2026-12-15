# Sourced by Magisk or KernelSU. No module is inserted during installation.
[ "$ARCH" = arm64 ] || abort "Android MCP requires arm64"
[ "$API" -ge 31 ] || abort "Android MCP requires Android 12 or later"
set_perm_recursive "$MODPATH" 0 0 0750 0640
set_perm "$MODPATH/amcp-bridge" 0 0 0700
set_perm "$MODPATH/service.sh" 0 0 0700
[ -f "$MODPATH/pair.sh" ] && [ ! -L "$MODPATH/pair.sh" ] || abort "Missing module selector"
. "$MODPATH/pair.sh"
amcp_select "$MODPATH" || abort "No complete module pair matches this kernel"
ui_print "Android MCP · $AMCP_KEY"
ui_print "Start after boot. Grant Root inside Android MCP to connect."
