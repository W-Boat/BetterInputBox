#!/usr/bin/env bash
set -euo pipefail
mkdir -p app/build/screenshots
adb shell mkdir -p /data/local/tmp/bib
adb shell settings put secure show_ime_with_hard_keyboard 1
trap 'adb pull /data/local/tmp/bib/. app/build/screenshots/ || true' EXIT
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.disposableEmulator=yes --stacktrace
adb shell test -s /data/local/tmp/bib/today.png
