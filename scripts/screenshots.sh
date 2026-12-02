#!/usr/bin/env bash
# Runs inside the CI emulator. Installs the debug APK, turns the services on, then captures each island state.
set -x
PKG=com.sivamani.duoisland
OUT=screenshots
mkdir -p "$OUT"

adb install -r app/build/outputs/apk/debug/app-debug.apk
# Fake a centred punch-hole camera like the Fold7 cover screen.
adb shell cmd overlay enable com.android.internal.display.cutout.emulation.hole || true
adb shell cmd notification allow_listener $PKG/$PKG.IslandNotificationListener || true
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.IslandAccessibilityService
adb shell settings put secure accessibility_enabled 1
sleep 6

# Let the emulator settle (avoids launcher "not responding" dialogs in shots).
sleep 20
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true

i=1
adb shell input keyevent KEYCODE_HOME
sleep 2
for s in idle media media_expanded banner call call_expanded charging; do
  adb shell am broadcast -a com.sivamani.duoisland.DEMO -p $PKG --es demo $s
  sleep 3
  adb exec-out screencap -p > "$OUT/0${i}-$s.png"
  i=$((i+1))
done

adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true
adb shell am broadcast -a com.sivamani.duoisland.DEMO -p $PKG --es demo idle
adb shell am start -n $PKG/.MainActivity
sleep 6
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true
sleep 1
adb exec-out screencap -p > "$OUT/00-settings.png"

# Short clip of the expand/collapse spring.
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell am broadcast -a com.sivamani.duoisland.DEMO -p $PKG --es demo media
sleep 2
adb shell screenrecord --time-limit 7 /sdcard/island.mp4 &
REC=$!
sleep 1
adb shell am broadcast -a com.sivamani.duoisland.DEMO -p $PKG --es demo media_expanded
sleep 2.5
adb shell am broadcast -a com.sivamani.duoisland.DEMO -p $PKG --es demo media
sleep 1.5
adb shell am broadcast -a com.sivamani.duoisland.DEMO -p $PKG --es demo banner
wait $REC
sleep 1
adb pull /sdcard/island.mp4 "$OUT/island.mp4" || true
adb shell dumpsys window windows | grep -i -A3 duoisland > "$OUT/windows.txt" || true
adb logcat -d -s DuoIsland:* AndroidRuntime:E > "$OUT/logcat.txt" || true
ls -la "$OUT"
