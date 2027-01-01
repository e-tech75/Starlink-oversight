#!/usr/bin/env bash
# Kjører appen i emulatoren mot en falsk antenne, og kutter nettet når testen ber om det.
set -u
size=$1
rm -f /tmp/dish-down
if [ "$size" = nettbrett ]; then adb shell wm size 1920x1200; adb shell wm density 240; adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton; adb shell settings put system font_scale 1.2; fi # som en Galaxy Tab A9+ med stor skrift
adb shell settings put global window_animation_scale 0
adb logcat -c
targets="1.1.1.1 8.8.8.8"

# Sjekk nettet i emulatoren uten appen først, så en død emulator ikke ser ut som en feil i appen.
nett() { adb shell "toybox nc -z -w 2 $1 $2 && echo NAADD" 2>/dev/null | grep -q NAADD; }
klart=nei
for i in $(seq 30); do
  if nett 192.168.100.1 9200 && nett 1.1.1.1 443; then klart=ja; break; fi
  if [ "$i" = 15 ]; then echo "Nettet i emulatoren er dødt, slår Wi-Fi av og på"; adb shell svc wifi disable; sleep 3; adb shell svc wifi enable; fi
  sleep 2
done
echo "Nett i emulatoren: $klart (forsøk $i). Antennen fra verten: $(nc -z -w 2 192.168.100.1 9200 && echo svarer || echo svarer ikke)"
if [ "$klart" = nei ]; then adb shell ip addr; adb shell ip route; echo "Emulatoren har ikke nett"; exit 3; fi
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
adb shell dumpsys deviceidle whitelist +no.oversight.starlink >/dev/null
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
adb logcat -d -s OversightTest:I OversightUpdate:W | tail -20
kill $watch 2>/dev/null
# Bildene legges også i loggen, siden artifact-lageret ikke er tilgjengelig overalt.
for f in bilder/"$size"/*.png; do
  if command -v convert >/dev/null; then convert "$f" -resize 50% -quality 82 "$f.jpg"; else cp "$f" "$f.jpg"; fi
  echo "::group::Skjermbilde $(basename "$f" .png)"; base64 -w0 "$f.jpg"; echo; echo "::endgroup::"
  rm "$f.jpg"
done
# Emulatoren står på engelsk, så en ny installasjon skal starte på engelsk.
grep -q "The line is" ui.xml || { echo "Utgivelsen viste ikke linja"; exit 1; }
# Uten antenne, slik det er hjemme før den er montert, og med Wi-Fi som faller ut mens appen er åpen.
lever() { adb shell pidof no.oversight.starlink >/dev/null || { echo "Appen stoppet: $1"; adb logcat -d -b crash | tail -40; exit 1; }; }
sudo iptables -I OUTPUT -d 192.168.100.1 -j DROP
adb logcat -b crash -c
adb shell am force-stop no.oversight.starlink
adb shell am start -W -n no.oversight.starlink/.MainActivity
sleep 30; lever "uten antenne"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml > ui.xml
adb exec-out screencap -p > uten.png; if command -v convert >/dev/null; then convert uten.png -resize 50% -quality 82 uten.jpg; else cp uten.png uten.jpg; fi
echo "::group::Skjermbilde uten-antenne"; base64 -w0 uten.jpg; echo; echo "::endgroup::"
grep -q "Dish not found" ui.xml || { echo "Appen sa ikke fra at antennen mangler"; exit 1; }
for i in 1 2 3; do adb shell svc wifi disable; sleep 4; lever "Wi-Fi av"; adb shell svc wifi enable; sleep 7; lever "Wi-Fi på"; done
echo "Uten antenne og med ustabilt Wi-Fi: ok"
# Alle testene må ha kjørt, ikke bare de som rakk det før en krasj.
n=$(grep -c "@Test" app/src/androidTest/kotlin/no/oversight/starlink/AppTest.kt)
grep -q "^OK ($n tests)" resultat.txt || { echo "Ikke alle de $n testene besto"; exit 1; }
