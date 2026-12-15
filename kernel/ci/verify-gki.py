#!/usr/bin/env python3
"""Check both ARM64 artifacts and record their build identities."""
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def inspect(path, branch):
    with path.open("rb") as f:
        header = f.read(20)
    require(header[:6] == b"\x7fELF\x02\x01" and header[16:] == b"\x01\0\xb7\0",
            f"{path} is not an AArch64 relocatable object")

    def field(key):
        return subprocess.check_output(["modinfo", "-F", key, str(path)], text=True).strip()

    require(field("name") == path.stem, f"Wrong module in {path}")
    magic = field("vermagic")
    android, lts = branch.split("-")
    require(magic.startswith(lts + "."), f"Wrong kernel version in {path}: {magic}")
    tag = re.search(r"-(android[0-9]+)(?:-|\s|$)", magic)
    require(not tag or tag[1] == android, f"Wrong Android KMI branch in {path}: {magic}")
    return {"vermagic": magic, "depends": list(filter(None, field("depends").split(",")))}


def main(branch, directory, kernel, source):
    out = Path(directory)
    manifest = ET.parse(out / "manifest.xml")
    project = manifest.find("./project[@name='kernel/common']")
    require(project is not None and project.get("revision") == kernel, "Kernel revision mismatch")
    modules = {name: inspect(out / (name + ".ko"), branch)
               for name in ("amcp_session", "amcp_broker")}
    require(len({m["vermagic"] for m in modules.values()}) == 1, "Module versions differ")
    require("amcp_session" in modules["amcp_broker"]["depends"], "Session dependency missing")
    require("amcp_broker" not in modules["amcp_session"]["depends"], "Circular dependency")
    result = {"branch": branch, "arch": "arm64", "kernelCommit": kernel,
              "sourceCommit": source, "modules": modules}
    data = json.dumps(result, indent=2)
    (out / "metadata.json").write_text(data + "\n", encoding="utf-8")
    print(data)


if __name__ == "__main__":
    main(*sys.argv[1:])
