#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${sdk:?Set ANDROID_HOME to the Android SDK directory}"
android="$sdk/platforms/android-${ANDROID_API:-36}/android.jar"
d8="$sdk/build-tools/${BUILD_TOOLS:-35.0.0}/lib/d8.jar"
[[ -r "$android" && -r "$d8" ]] || {
    printf 'Check Android platform and Build Tools paths:\n%s\n%s\n' "$android" "$d8" >&2
    exit 1
}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes"
# The SDK entry point is generated for the sample only. Echo contains the tool logic.
cat > "$tmp/McpPlugin.java" <<'JAVA'
package org.example.echo;
import android.content.Context;
public final class McpPlugin extends Echo {
    public McpPlugin(Context shell, Context system, String group) { super(group); }
}
JAVA
javac --release 8 -g:none -encoding UTF-8 -classpath "$android" -d "$tmp/classes" Echo.java "$tmp/McpPlugin.java"
java -cp "$d8" com.android.tools.r8.D8 --release --min-api 31 --lib "$android" \
    --output "$tmp" "$tmp"/classes/org/example/echo/*.class

python3 - "$tmp/classes.dex" <<'PY'
import hashlib, json, os, pathlib, re, sys, zipfile
from urllib.parse import urlsplit

version = os.getenv("VERSION_NAME", "1.0.0")
code = os.getenv("VERSION_CODE", "1")
if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]{0,63}", version) or not re.fullmatch(r"[1-9][0-9]{0,17}", code):
    sys.exit("Check VERSION_NAME and VERSION_CODE")
name = "echo-" + version + ".zip"
url = os.getenv("RELEASE_URL", "")
if url:
    u = urlsplit(url)
    if (u.scheme != "https" or not u.hostname or u.username is not None or u.port not in (None, 443)
            or not re.fullmatch(r"[A-Za-z0-9_.~:/%+@=-]{1,2048}", url) or version not in u.path):
        sys.exit("RELEASE_URL must be a public versioned HTTPS asset URL without credentials or query")

dex = pathlib.Path(sys.argv[1]).read_bytes()
config = pathlib.Path("config.json").read_bytes()
json.loads(config)
release = dict(group="echo", versionCode=int(code), versionName=version)
plugin = dict(release, package="org.example.echo", apiVersion=1, dexSha256=hashlib.sha256(dex).hexdigest())
out = pathlib.Path("dist")
out.mkdir(exist_ok=True)
archive = out / name
with zipfile.ZipFile(archive, "w") as z:
    # Keep the same timestamps and file order on every build.
    for entry, data in [("plugin.json", json.dumps(plugin)), ("classes.dex", dex), ("config.json", config)]:
        z.writestr(zipfile.ZipInfo(entry), data)
digest = hashlib.sha256(archive.read_bytes()).hexdigest()
manifest = dict(release, url=url or "./" + name, sha256=digest)
(out / "android-mcp.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
print(digest, archive)
print(out / "android-mcp.json")
PY
