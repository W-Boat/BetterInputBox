#!/usr/bin/env bash
set -euo pipefail

package=dev.wboat.betterinputbox.mean
results=device-results
report=$results/instrumentation.txt
mkdir -p "$results/screenshots"

# Never opt a physical device into the fixture suite.
case "$(adb shell getprop ro.hardware | tr -d '\r')" in
  ranchu|goldfish) ;;
  *) echo 'A disposable Android emulator is required.' >&2; exit 1 ;;
esac
# A boot-complete broadcast can precede the launcher's first frame by several seconds.
# Do not inject key events into the not-yet-focused launcher during first boot.
timeout 40s adb shell am wait-for-broadcast-idle >/dev/null || true
adb shell wm dismiss-keyguard
adb shell settings put system screen_off_timeout 1800000
adb shell settings put global stay_on_while_plugged_in 7
# Keep a realistic 400 dp layout without forcing the CPU renderer to draw a 1080p launcher.
adb shell wm size 600x1260
adb shell wm density 240
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb install -r -t BetterInputBox.apk
adb install -r -t instrumentation.apk
adb shell mkdir -p /data/local/tmp/bib
adb shell settings put secure show_ime_with_hard_keyboard 1
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global "$scale" 1
done
adb shell dumpsys webviewupdate | tee "$results/webview.txt"
timeout 35s adb shell am wait-for-broadcast-idle >/dev/null || true
adb shell wm dismiss-keyguard
adb shell pm grant "$package" android.permission.READ_CALENDAR
adb shell pm grant "$package" android.permission.WRITE_CALENDAR
sleep 8
adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' > "$results/startup-focus.txt" || true
if grep -Fq 'Application Not Responding: com.android.launcher3}' "$results/startup-focus.txt"; then
  echo 'Restarting the unresponsive AOSP launcher before instrumentation.'
  adb shell am force-stop com.android.launcher3
  sleep 4
fi
adb logcat -b main -b system -b crash -b events -c
adb logcat -b crash -b system -b main -v threadtime Journey:I AndroidRuntime:E ActivityManager:E DEBUG:E Watchdog:E '*:S' > "$results/live.txt" &
monitor=$!

# Pull partial evidence before the runner shuts down the emulator, including on timeouts.
collect_results() {
  local status=$?
  set +e
  kill "$monitor" 2>/dev/null
  timeout 8s adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' > "$results/finish-focus.txt"
  timeout 25s adb pull /data/local/tmp/bib/. "$results/screenshots/" || status=1
  timeout 10s adb logcat -d -b events -v brief am_crash:I am_anr:I '*:S' > "$results/events.txt" || status=1
  timeout 10s adb logcat -d -b crash -b system -b main -v threadtime AndroidRuntime:E ActivityManager:E DEBUG:E '*:S' \
    > "$results/errors.txt" || status=1
  if grep -Fq "$package" "$results/events.txt" ||
     grep -Fq -e "Process: $package," -e "ANR in $package" -e ">>> $package <<<" "$results/errors.txt"; then
    echo 'App crash or ANR detected. See the device test reports.' >&2
    status=1
  fi
  for screen in empty meanings today history settings alerts search calendar; do
    if [[ ! -s "$results/screenshots/$screen.png" ]]; then
      echo "Missing screenshot: $screen" >&2
      status=1
    fi
  done
  exit "$status"
}
trap collect_results EXIT

# adb can return zero even if the runner crashes, skips tests or reports assertion failures.
timeout 6m adb shell am instrument -w -r -e disposableEmulator yes \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$report"
passed=$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0$' "$report" || true)
if (( passed < 9 )) || grep -Eq '^INSTRUMENTATION_(FAILED|ABORTED|STATUS_CODE: -)' "$report" ||
   ! grep -Fxq 'INSTRUMENTATION_CODE: -1' "$report" || ! grep -Fxq "OK ($passed tests)" "$report"; then
  echo "Incomplete or failed instrumentation run ($passed cases passed)." >&2
  exit 1
fi
