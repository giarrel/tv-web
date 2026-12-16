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
    curl -sS -o /dev/null --retry 3 --max-time 20 "$url" || { echo "Testadresse nicht erreichbar: $url"; exit 1; }
done

(yes || true) | sdkmanager --install emulator platform-tools "$IMAGE" > /dev/null
echo no | avdmanager create avd --force -n tv -k "$IMAGE" -d tv_1080p
# Erzeugt den adb-Schlüssel, bevor der Emulator ihn einliest.
adb start-server
emulator -avd tv -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 3072 \
    > build/smoke/emulator.log 2>&1 &
python3 -m http.server 8000 --directory smoke > /dev/null 2>&1 &

finish() {
    timeout 20 adb exec-out screencap -p > build/smoke/end.png || true
    timeout 20 adb logcat -d > build/smoke/logcat.txt || true
    timeout 20 adb emu kill > /dev/null 2>&1 || true
    kill %1 2> /dev/null || true
    kill %2 2> /dev/null || true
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
adb shell dumpsys activity activities | grep -qE 'ResumedActivity.*SetupActivity'

# 2. Die Testseite lädt, Werbung nicht.
adb shell am force-stop "$APP"
adb logcat -c
adb shell am start -W -n "$APP/io.github.giarrel.tvweb.MainActivity" -d http://10.0.2.2:8000/
wait_for 'SMOKE second' 90
wait_for 'SMOKE first control=1 ads=000' 1
wait_for 'SMOKE second control=1 ads=000' 1
adb exec-out screencap -p > build/smoke/page.png

# 3. Die OK-Taste klickt an der Zeigerposition, das Pop-up bleibt zu.
adb shell input keyevent KEYCODE_DPAD_RIGHT
adb shell input keyevent KEYCODE_DPAD_CENTER
wait_for 'SMOKE click popup=blocked' 20
adb exec-out screencap -p > build/smoke/click.png

# 4. Zurück auf der Startseite öffnet das Menü.
adb shell input keyevent KEYCODE_BACK
sleep 2
adb exec-out screencap -p > build/smoke/menu.png
adb shell pidof "$APP" > /dev/null
echo "Alles in Ordnung."
