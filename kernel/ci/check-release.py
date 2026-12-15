#!/usr/bin/env python3
"""Validate the bytes sent to Magisk, without loading the kernel modules."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def symbols(text):
    return {fields[1]: int(fields[0], 16) for row in text.splitlines() if (fields := row.split())}


def main(work, name, release):
    pair = work / "inputs/android12-5.10"
    metadata = json.loads((pair / "metadata.json").read_text())
    known = symbols((work / "downloads/vmlinux.symvers").read_text())
    known.update(symbols((work / "modules/Module.symvers").read_text()))
    out = work / "dist"
    key = "5.10-android12-9/arm64-4096"
    prefix = f"amcp-kernel/1/{key}/"
    with zipfile.ZipFile(out / name) as package:
        expected = {"amcp-bridge", "amcp-bridge.sha256", "customize.sh", "service.sh",
                    "module.prop", "events-v1", "skip_mount", "pair.sh", prefix + "sha256"}
        digests = []
        for module, info in metadata["modules"].items():
            ko = pair / (module + ".ko")
            require(info["vermagic"].split()[0] == release, "Unexpected kernel release")
            require(package.read(prefix + ko.name) == ko.read_bytes(), f"Package changed {ko.name}")
            expected.add(prefix + ko.name)
            digest = hashlib.sha256(ko.read_bytes()).hexdigest()
            digests.append(digest)
            versions = subprocess.check_output(["modprobe", "--show-modversions", ko], text=True)
            used = symbols(versions)
            require("module_layout" in used and used.items() <= known.items(), f"CRC mismatch in {ko.name}")
            syms = subprocess.check_output(["nm", ko], text=True)
            require("__cfi_check" in syms.split(), f"Missing CFI in {ko.name}")
            info.update(sha256=digest, verifiedSymbols=len(used))
        require(sorted(package.namelist()) == sorted(expected), "Unexpected files in Magisk ZIP")
        require(package.read(prefix + "sha256").decode().splitlines() == digests, "Bad module hashes")
        bridge = package.read("amcp-bridge")
        require(bridge[:6] == b"\x7fELF\x02\x01" and bridge[16:20] == b"\x03\0\xb7\0", "Expected ARM64 PIE")
        bridge_sha = hashlib.sha256(bridge).hexdigest()
        require(package.read("amcp-bridge.sha256").decode().strip() == bridge_sha, "Bad bridge hash")
        props = dict(line.split("=", 1) for line in package.read("module.prop").decode().splitlines() if "=" in line)
        metadata.update(version=props["version"], target=key, gkiBuild=13436420,
                        gkiTag="android12-5.10-2025-05_r1", bridgeSHA256=bridge_sha,
                        zipSHA256=hashlib.sha256((out / name).read_bytes()).hexdigest())
    (out / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n")


if __name__ == "__main__":
    main(Path(sys.argv[1]), *sys.argv[2:])
