#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ -e .git ]]; then
    tracked=$(git ls-files -- plugins kernel/build extensions/android/build '*.ko' ':(glob)**/McpPlugin.java' ':(glob)**/xposed_init' '*.apk' '*.apk.idsig' '*.aab' '*.jks' '*.p12')
    if [[ -n $tracked ]] || ! git check-ignore -q --no-index plugins/local-source \
            || ! git check-ignore -q --no-index kernel/build/local-source \
            || git check-ignore -q --no-index kernel/amcp_broker.c; then
        echo 'Keep private adapters, device data, binaries and signing keys out of the public project.' >&2
        exit 1
    fi
fi

out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp="${JSON_JAR:?Set JSON_JAR to org.json:json:20250107}:${ANDROID_HOME:?}/platforms/android-36/android.jar"
bash tests/sensors/generate.sh "$out/aidl"
javac --release 17 -encoding UTF-8 -cp "$cp" -d "$out" $(find "$out/aidl" app/src/main/java tests -name '*.java')
for test in KernelBundleTest GitPluginsTest PluginConfigTest PluginArchiveTest PluginAliasesTest PluginsTest PluginScopeTest PluginJournalTest AppEndpointsTest ActionBudgetTest NavigationFailureTest control.SecondarySelectionTest control.TransferLedgerTest control.PreviewSizeTest control.DisplayAudioTest control.FocusedWindowTest control.StandbyTimerTest; do
    java -cp "$out:$cp" "io.github.lightjunction.androidmcp.core.$test"
done
java -cp "$out:$cp" io.github.lightjunction.androidmcp.core.control.GuideTest
java -cp "$out:$cp" io.github.lightjunction.androidmcp.sensors.SensorToolsTest
if (( $# )); then python3 tests/check_apk.py "$@"; fi
