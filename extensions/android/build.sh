#!/usr/bin/env bash
# Build the public Android control extension independently of the Core APK.
set -euo pipefail
cd "$(dirname "$0")"
case "$*" in
    '') ;;
    --test) : "${JSON_JAR:?Set JSON_JAR to org.json:json:20250107 for tests}" ;;
    *) echo "Usage: bash extensions/android/build.sh [--test]" >&2; exit 2 ;;
esac
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
android="$ANDROID_HOME/platforms/android-36/android.jar"
d8="$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar"
root=../..
src="$root/app/src/main/java"
core=io/github/lightjunction/androidmcp/core
mkdir -p build
work=$(mktemp -d "$PWD/build/work.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
mkdir -p "$work"/{core,classes,dex}
bash "$root/tests/sensors/generate.sh" "$work/aidl"
# Compile real Core interfaces as provided dependencies, without packaging them.
version=$(sed -n "s/^[[:space:]]*versionName '\\([0-9.]*\\)'/\\1/p" "$root/app/build.gradle")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
printf 'package io.github.lightjunction.androidmcp.core; final class BuildConfig { static final String VERSION_NAME="%s"; }\n' "$version" > "$work/BuildConfig.java"
javac_opts=(--release 17 -encoding UTF-8 -g:none -proc:none)
javac "${javac_opts[@]}" -cp "$android" -d "$work/core" -sourcepath "$src:$work/aidl" \
    "$work/BuildConfig.java" "$src/$core"/{KernelPages,PluginEnvironment,PluginArchive}.java \
    "$src/$core/control"/{ControlLink,Takeover}.java
jar --create --file "$work/api.jar" -C "$work/core" .
# The only host entry point lives inside the ZIP, matching the Echo sample.
cat > "$work/McpPlugin.java" <<'JAVA'
package io.github.lightjunction.androidmcp.plugin.android;
import android.content.Context;
public final class McpPlugin extends AndroidControl {
    public McpPlugin(Context shell, Context system, String group) { super(shell,group); }
}
JAVA
mapfile -t files < <(find src -name '*.java' | LC_ALL=C sort)
javac "${javac_opts[@]}" -cp "$work/api.jar:$android" -d "$work/classes" \
    "$work/McpPlugin.java" "${files[@]}"
jar --create --file "$work/plugin.jar" -C "$work/classes" .
java -cp "$d8" com.android.tools.r8.D8 --release --min-api 31 --lib "$android" \
    --classpath "$work/api.jar" --output "$work/dex" "$work/plugin.jar"
python3 - "$work/dex" "$work/android-control.zip" <<'PY'
import hashlib, json, pathlib, sys, zipfile
root = pathlib.Path(sys.argv[1])
if sorted(path.name for path in root.iterdir()) != ['classes.dex']:
    sys.exit("The plugin format requires one DEX")
dex = (root / 'classes.dex').read_bytes()
meta = json.loads(pathlib.Path('plugin.json').read_text())
meta['dexSha256'] = hashlib.sha256(dex).hexdigest()
with zipfile.ZipFile(sys.argv[2], 'w') as archive:
    archive.writestr(zipfile.ZipInfo("plugin.json"), json.dumps(meta, sort_keys=True))
    archive.writestr(zipfile.ZipInfo("classes.dex"), dex)
PY
if [[ "$*" == --test ]]; then
    if [[ -f "$src/$core/ZuseNative.java" ]]; then
        javac "${javac_opts[@]}" -cp "$android" -d "$work/optional" "$src/$core/ZuseNative.java"
    fi
    cp="$JSON_JAR:$work/plugin.jar:$work/api.jar:$work/optional:$android"
    javac "${javac_opts[@]}" -cp "$cp" -d "$work/tests" tests/*.java
    for suite in core.ControlArchiveTest plugin.android.NavigationTest plugin.android.display.PoolTest; do
        java -cp "$work/tests:$cp" "io.github.lightjunction.androidmcp.$suite" "$work/android-control.zip"
    done
fi
mv "$work/android-control.zip" build/android-control.zip
(cd build && sha256sum android-control.zip | tee android-control.zip.sha256)
