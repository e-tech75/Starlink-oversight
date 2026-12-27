#!/usr/bin/env bash
# Kjører appen i emulatoren mot en falsk antenne, og kutter nettet når testen ber om det.
set -u
size=$1
rm -f /tmp/dish-down
if [ "$size" = nettbrett ]; then adb shell wm size 2560x1600; adb shell wm density 320; fi
adb shell settings put global window_animation_scale 0
adb logcat -c
targets="1.1.1.1 8.8.8.8"
(
  adb logcat -s OversightTest:I | while read -r line; do
    case "$line" in
      *KUTT*) touch /tmp/dish-down; for t in $targets; do sudo iptables -I OUTPUT -d "$t" -j DROP; done; echo "Nettet er kuttet" ;;
      *GJENOPPRETT*) rm -f /tmp/dish-down; for t in $targets; do sudo iptables -D OUTPUT -d "$t" -j DROP; done; echo "Nettet er tilbake" ;;
    esac
  done
) &
watch=$!
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell pm grant no.oversight.starlink android.permission.POST_NOTIFICATIONS
adb shell am instrument -w no.oversight.starlink.test/androidx.test.runner.AndroidJUnitRunner | tee resultat.txt
mkdir -p "bilder/$size"
adb pull /sdcard/Android/data/no.oversight.starlink/files/Pictures/. "bilder/$size/"
# Utgivelsen er krympet av R8, så den må også vises at starter og når antennen.
adb uninstall no.oversight.starlink >/dev/null
adb install app/build/outputs/apk/release/app-release.apk
adb shell am start -W -n no.oversight.starlink/.MainActivity
sleep 25
adb exec-out screencap -p > "bilder/$size/utgivelse.png"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml > ui.xml
adb logcat -d -s AndroidRuntime:E > "bilder/$size/krasj.txt"
kill $watch 2>/dev/null
grep -q "Linja er" ui.xml || { echo "Utgivelsen viste ikke linja"; exit 1; }
grep -q "^OK (3 tests)" resultat.txt
