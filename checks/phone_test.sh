#!/bin/bash
# Uses the app on a test phone: writes a text, waits for the reply, and checks that the memory is given back.
set -euo pipefail
app=io.github.wookieboycot.characterchat; mkdir -p screens
# Small copies of the pictures go in the log too.
pictures() { for f in screens/*.png; do convert "$f" -resize 360x -quality 60 small.webp && echo "PICTURE $(basename "$f" .png) $(base64 -w0 small.webp)"; done; }
trap pictures EXIT
shot() { adb exec-out screencap -p > "screens/$1.png"; }
ui() { adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true; adb shell cat /sdcard/ui.xml; }
fail() { shot failed; ui > screens/failed.xml || true; adb logcat -d -t 2000 > screens/log.txt
  echo "FAILED: $1"; ui | grep -oE '(text|content-desc)="[^"]+"' | head -40; grep -E "AndroidRuntime|characterchat" screens/log.txt | tail -40; exit 1; }
wait_for() { for _ in $(seq 1 "$2"); do if ui | grep -q "$1"; then return; fi; sleep 1; done; fail "$1 never showed up"; }
tap() { local b; b=$(ui | grep -o "$1=\"$2\"[^>]*bounds=\"\[[0-9,]*\]\[[0-9,]*\]\"" | head -1 | grep -o '\[.*\]' | tr -c '0-9' ' '); [ -n "$b" ] || fail "$2 isn't on the screen"; set -- $b; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); }
ram() { adb shell dumpsys meminfo $app | grep -m1 "TOTAL PSS" | awk '{print $3}'; }

# The home screen of a freshly started test phone often freezes for a moment. Its message would cover the app.
adb shell settings put global hide_error_dialogs 1; sleep 20; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1 || true
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $app android.permission.POST_NOTIFICATIONS
adb shell am start -W -n $app/.ChatActivity
wait_for "needs an AI model" 30; shot 1-new
adb shell am force-stop $app
adb push tiny.gguf /data/local/tmp/tiny.gguf
adb shell chmod 644 /data/local/tmp/tiny.gguf
adb shell run-as $app sh -c "'mkdir -p no_backup/models shared_prefs && cp /data/local/tmp/tiny.gguf no_backup/models/qwen-4b.gguf'"
echo '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="model">qwen-4b</string><boolean name="autoUpdate" value="false" /><string name="unload">WHILE_OPEN</string></map>' > settings.xml
adb push settings.xml /data/local/tmp/settings.xml; adb shell chmod 644 /data/local/tmp/settings.xml
adb shell run-as $app sh -c "'cp /data/local/tmp/settings.xml shared_prefs/settings.xml'"
adb shell am start -W -n $app/.ChatActivity
wait_for "resting until you text" 30
adb shell cmd connectivity airplane-mode enable
tap class android.widget.EditText; sleep 1
adb shell input text "hey%sare%syou%sup"; shot 2-keyboard
tap content-desc Send
sleep 1; shot 3-writing
wait_for '"online"' 90; shot 4-reply
loaded=$(ram)
adb shell input keyevent KEYCODE_BACK; sleep 1
tap content-desc Send; tap content-desc Settings; wait_for "AI model" 15; shot 5-settings
adb shell input keyevent KEYCODE_BACK; sleep 1; tap content-desc "Open character"; wait_for "Personality" 15; shot 6-character
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell cmd uimode night yes; sleep 3; wait_for "Mia" 15; shot 7-dark
adb shell input keyevent KEYCODE_HOME; sleep 6
after=$(ram); echo "RAM: $loaded KB loaded, $after KB after leaving"
[ "$after" -lt "$loaded" ] || fail "The memory wasn't given back"
adb shell am start -W -n $app/.ChatActivity; wait_for "resting until you text" 15
adb logcat -d | grep -A15 "FATAL EXCEPTION" && fail "The app crashed" || true
echo "Phone test passed"
