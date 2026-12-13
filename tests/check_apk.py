#!/usr/bin/env python3
"""Verify the packaged manifest and compiled output, including optional built-in ZIPs."""
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile
import sys

BIND = 'android.permission.BIND_ACCESSIBILITY_SERVICE'
REMOVED = [b'/access/AccessService;', b'/control/AccessSettings;', b'/control/AccessGate;',
           b'/control/GuideZoom;', b'/core/AppEndpoints;', b'/core/ScreenLease;',
           b'Landroid/accessibilityservice/AccessibilityService;']


def verify(archive, origin):
    for entry in archive.namelist():
        if entry.endswith(".dex"):
            data = archive.read(entry)
            for descriptor in REMOVED:
                if descriptor in data:
                    raise ValueError(f"{origin}/{entry} contains {descriptor.decode()}. Run a clean build.")
        elif entry.startswith("assets/factory-plugins/") and entry.endswith(".zip"):
            with ZipFile(BytesIO(archive.read(entry))) as plugin:
                if 'classes.dex' not in plugin.namelist():
                    raise ValueError(f"Missing plugin DEX in {entry}")
                verify(plugin, f"{origin}/{entry}")


def check(apk):
    with ZipFile(apk) as archive:
        manifest = archive.read("AndroidManifest.xml")
        if any(BIND.encode(enc) in manifest for enc in ("utf-8", "utf-16-le")):
            raise ValueError(f"{apk} still registers a foreground accessibility service")
        if "classes.dex" not in archive.namelist():
            raise ValueError(f"Missing DEX in {apk}")
        verify(archive, apk)
    print(f"{apk.name} passed manifest and DEX checks")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        raise SystemExit("Supply at least one APK to verify")
    for file in sys.argv[1:]:
        check(Path(file))
