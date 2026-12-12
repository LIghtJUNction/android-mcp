#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ -e .git ]]; then
    tracked=$(git ls-files -- plugins ':(glob)**/McpPlugin.java' ':(glob)**/xposed_init' '*.apk' '*.apk.idsig' '*.aab' '*.jks' '*.p12')
    if [[ -n $tracked ]] || ! git check-ignore -q --no-index plugins/local-source; then
        echo 'Keep local plugins, APKs and signing keys out of the public project.' >&2
        exit 1
    fi
fi

out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp="${JSON_JAR:?Set JSON_JAR to org.json:json:20250107}:${ANDROID_HOME:?}/platforms/android-36/android.jar"
javac --release 17 -encoding UTF-8 -cp "$cp" -d "$out" $(find app/src/main/java tests -name '*.java')
for test in PluginsTest control.AccessToolsTest control.PreviewSizeTest control.FocusedWindowTest control.StandbyTimerTest access.AccessRevisionTest; do
    java -cp "$out:$cp" "io.github.lightjunction.androidmcp.core.$test"
done
java -cp "$out:$cp" io.github.lightjunction.androidmcp.core.control.GuideTest
