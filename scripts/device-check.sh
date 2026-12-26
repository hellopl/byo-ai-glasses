#!/usr/bin/env bash
# Runs the tests of the app on a connected emulator or phone and collects the pictures into screens/.
set -uo pipefail
cd "$(dirname "$0")/.."
app=pl.hellopl.byoaiglasses
out=android/app/build/outputs/apk
adb install -r -g "$out/debug/app-debug.apk" && adb install -r "$out/androidTest/debug/app-debug-androidTest.apk" || exit 1
adb shell cmd locale set-app-locales $app --locales "${LOCALE:-en}"
# A slow emulator complains about itself on top of the app: keep that out of the pictures.
adb shell settings put global hide_error_dialogs 1
adb logcat -c
adb shell am instrument -w "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee instrument.log
adb logcat -d > logcat.txt
adb pull "/sdcard/Android/data/$app/files/screens" screens
grep -q '^OK (' instrument.log || exit 1

# The app updates itself: newer/ plays the user's server. Only an emulator reaches this computer as 10.0.2.2.
[ -f newer/apk ] || { echo "no newer/apk, the update is not checked"; exit 0; }
(cd newer && exec python3 -m http.server 8799 >/dev/null 2>&1) & web=$!
trap 'kill $web' EXIT
version() { adb shell dumpsys package $app | grep -m1 versionName | tr -d ' \r'; }
# Taps a button by its text.
tap() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local at
  at=$(adb exec-out cat /sdcard/ui.xml | grep -oE "text=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]" | head -1 | grep -oE '[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+' | tr ',][' '   ')
  [ -n "$at" ] || return 1
  # shellcheck disable=SC2086
  set -- $at
  adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
}
{
  echo "before: $(version)"
  adb shell am force-stop $app
  echo '<map><string name="server_url">http://10.0.2.2:8799</string></map>' |
    adb shell "run-as $app sh -c 'mkdir -p shared_prefs && cat > shared_prefs/settings.xml'"
  adb shell appops set $app REQUEST_INSTALL_PACKAGES allow
  adb shell am start -n $app/com.keonyrus.tupovision.MainActivity >/dev/null
  for _ in $(seq 20); do sleep 3; tap 'Update to 9.9.9' && break; done && echo "tapped the button"
  for _ in $(seq 40); do
    sleep 3
    [ "$(version)" = versionName=9.9.9 ] && break
    tap '(Update|UPDATE|Install)' && echo "Android asked for a confirmation"
  done
  echo "after: $(version)"
  sleep 5
  adb shell dumpsys notification --noredact | grep -oE 'Updated to [0-9.]+' | head -1
} 2>&1 | tee update.txt
grep -q '^after: versionName=9.9.9' update.txt && grep -q '^Updated to 9.9.9' update.txt
