#!/usr/bin/env bash
# The emulator side of mip-walk.yml: language, screen, app, pretend panel, walk.
set -u
kind="$1"; pkg="$2"; out="$3"
mkdir -p "$out"
adb wait-for-device; adb root; sleep 3; adb wait-for-device
adb shell "setprop persist.sys.locale ru-RU; setprop persist.sys.timezone Europe/Berlin; stop; start"
sleep 12; adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done; sleep 15
if [ "$kind" = tv ]; then adb shell "wm size 1920x1080; wm density 320"; fi
adb shell "settings put global window_animation_scale 0; settings put secure immersive_mode_confirmations confirmed; settings put system screen_off_timeout 2147483647; input keyevent 82"
adb install -r -g app.apk || exit 1
python3 tools/ci/mip_panel.py "$PWD/video" > "$out/$kind-panel.log" 2>&1 &
adb logcat -c; adb logcat -v time > "$out/$kind-logcat.log" 2>/dev/null &
timeout 2400 python3 tools/ci/mip_walk.py "$kind" "$pkg" "$out"; code=$?
gzip -f "$out/$kind-logcat.log" || true
exit $code
