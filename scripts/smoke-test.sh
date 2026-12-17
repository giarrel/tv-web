#!/usr/bin/env bash
# Startet die App auf einem Android-TV-Emulator und prüft: uBlock Origin ist aktiv,
# Werbung wird geblockt, normale Seiten laden, die Fernbedienung klickt, Pop-ups bleiben zu.
# Läuft in GitHub Actions (Linux mit KVM).
set -euo pipefail
cd "$(dirname "$0")/.."

IMAGE='system-images;android-36;android-tv;x86_64'
APP=io.github.giarrel.tvweb.debug
PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export ANDROID_AVD_HOME="$PWD/build/avd"
mkdir -p build/smoke "$ANDROID_AVD_HOME"

# Ohne Blocker müssen die Werbeadressen erreichbar sein, sonst sagt der Test nichts aus.
for url in $(grep -oE "https://[^']+\.js" smoke/index.html); do
    if curl -fsSL -o /dev/null --retry 3 --max-time 20 "$url"; then reachable=$((${reachable:-0} + 1))
    else echo "Testadresse nicht erreichbar: $url"; fi
done
[ "${reachable:-0}" -ge 2 ]

(yes || true) | sdkmanager --install emulator platform-tools "$IMAGE" > /dev/null
echo no | avdmanager create avd --force -n tv -k "$IMAGE" -d tv_1080p
# Erzeugt den adb-Schlüssel, bevor der Emulator ihn einliest.
adb start-server
emulator -avd tv -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 3072 \
    > build/smoke/emulator.log 2>&1 &
emulator_pid=$!
python3 -m http.server 8000 --directory smoke > /dev/null 2>&1 &
server_pid=$!

finish() {
    timeout 20 adb exec-out screencap -p > build/smoke/end.png || true
    timeout 20 adb logcat -d > build/smoke/logcat.txt || true
    timeout 20 adb emu kill > /dev/null 2>&1 || true
    kill "$emulator_pid" "$server_pid" 2> /dev/null || true
}
trap finish EXIT

timeout 300 adb wait-for-device
timeout 300 bash -c 'until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done'

wait_for() { # Text im App-Protokoll, Sekunden
    for _ in $(seq "$2"); do
        if adb logcat -d -s TvWeb | grep -F "$1"; then return 0; fi
        sleep 1
    done
    echo "Nicht gesehen: $1"
    adb logcat -d -s TvWeb AndroidRuntime:E GeckoRuntime
    return 1
}

adb install -r app/build/outputs/apk/debug/app-debug.apk

# 1. Ohne Adresse erscheint die Einrichtung.
adb shell am start -W -n "$APP/io.github.giarrel.tvweb.MainActivity"
wait_for 'blocker ready' 180
sleep 5
adb exec-out screencap -p > build/smoke/setup.png
activities=$(adb shell dumpsys activity activities)
grep -qE 'ResumedActivity.*SetupActivity' <<< "$activities"

# 2. Die Testseite lädt, Werbung nicht.
adb shell am force-stop "$APP"
adb logcat -c
adb shell am start -W -n "$APP/io.github.giarrel.tvweb.MainActivity" -d http://10.0.2.2:8000/
wait_for 'SMOKE control=1 ads=0000' 90
adb exec-out screencap -p > build/smoke/page.png

# 3. Die Pfeiltaste wählt den Knopf aus, OK klickt ihn, das Pop-up bleibt zu.
adb shell input keyevent KEYCODE_DPAD_RIGHT
adb shell input keyevent KEYCODE_DPAD_CENTER
wait_for 'SMOKE click popup=blocked' 20
adb exec-out screencap -p > build/smoke/click.png

# 4. Zurück gedrückt halten öffnet das Menü, auch wenn es eine vorige Seite gibt.
adb shell input keyevent --longpress KEYCODE_BACK
sleep 2
adb exec-out screencap -p > build/smoke/menu.png
wait_for 'menu open' 1

# 5. Enden alle Seitenprozesse, auch der des Blockers, kommt die Seite zurück, weiter ohne Werbung.
adb shell input keyevent KEYCODE_BACK
adb logcat -c
tabs=$(adb shell ps -A -o PID,NAME | tr -d '\r' | grep -F "$APP:" | grep -i tab | awk '{ print $1 }')
adb shell run-as "$APP" kill -9 $tabs
wait_for 'content process gone' 30
wait_for 'SMOKE control=1 ads=0000' 60
sleep 2
adb exec-out screencap -p > build/smoke/recovered.png

# 6. Im Hintergrund bleibt die Seite beendet und kommt erst beim Zurückkehren wieder.
adb shell input keyevent KEYCODE_HOME
sleep 5
adb logcat -c
tabs=$(adb shell ps -A -o PID,NAME | tr -d '\r' | grep -F "$APP:" | grep -i tab | awk '{ print $1 }')
adb shell run-as "$APP" kill -9 $tabs
wait_for 'content process gone in background' 30
sleep 5
log=$(adb logcat -d -s TvWeb)
if grep -F 'reopening' <<< "$log"; then echo "Im Hintergrund neu geöffnet"; exit 1; fi
adb shell am start -W -n "$APP/io.github.giarrel.tvweb.MainActivity" -d http://10.0.2.2:8000/
wait_for 'SMOKE control=1 ads=0000' 60
sleep 2
adb exec-out screencap -p > build/smoke/returned.png

# 7. Mit den Pfeiltasten von Link zu Link, ins Textfeld, in einen fremden Rahmen und wieder heraus.
press() { for key in "$@"; do adb shell input keyevent "KEYCODE_$key"; sleep 1; done; }
adb shell am force-stop "$APP"
adb logcat -c
adb shell am start -W -n "$APP/io.github.giarrel.tvweb.MainActivity" -d http://10.0.2.2:8000/nav.html
wait_for 'title NAV' 90
sleep 3
press DPAD_DOWN
wait_for 'over n1' 10
press DPAD_RIGHT DPAD_RIGHT
wait_for 'over q' 10
adb exec-out screencap -p > build/smoke/nav.png
press DPAD_CENTER
wait_for 'focus q' 10
sleep 2
input=$(adb shell dumpsys input_method)
grep -q 'mInputShown=true' <<< "$input"
press BACK DPAD_DOWN
wait_for 'over r1c1' 10
press DPAD_CENTER
wait_for 'click r1c1 true' 10
press DPAD_DOWN DPAD_CENTER
wait_for 'click r2c1' 10
press DPAD_DOWN DPAD_CENTER
wait_for 'click p' 10
press DPAD_DOWN
wait_for 'over end' 10
adb exec-out screencap -p > build/smoke/nav-end.png
# Ein Hinweis verdeckt die Seite: Nur sein Knopf ist erreichbar, danach geht es auf der Seite weiter.
press DPAD_CENTER
wait_for 'click end true' 10
press DPAD_DOWN
adb exec-out screencap -p > build/smoke/nav-cover.png
press DPAD_CENTER
wait_for 'click accept' 10

# 8. Mit eingeschaltetem Mauszeiger klickt OK an der Zeigerposition.
adb shell am force-stop "$APP"
echo '<map><boolean name="cursor" value="true" /></map>' | adb shell "run-as $APP tee shared_prefs/config.xml"
adb logcat -c
adb shell am start -W -n "$APP/io.github.giarrel.tvweb.MainActivity" -d http://10.0.2.2:8000/
wait_for 'SMOKE control=1 ads=0000' 90
press DPAD_RIGHT DPAD_CENTER
wait_for 'SMOKE click popup=blocked' 20
adb exec-out screencap -p > build/smoke/cursor.png
echo "Alles in Ordnung."
