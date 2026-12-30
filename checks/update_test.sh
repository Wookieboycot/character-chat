#!/bin/bash
set -euo pipefail
sed '/^# The home screen of a freshly/,$d' checks/phone_test.sh > /tmp/tools.sh; . /tmp/tools.sh
open_app() { adb shell am start -W -n $app/.InboxActivity > /dev/null; }; back() { adb shell input keyevent KEYCODE_BACK; sleep 1; }
adb shell settings put global hide_error_dialogs 1; sleep 25
adb install out/old.apk; open_app; wait_for "Chats" 60; tap content-desc "Mia[^\"]*"; wait_for "Text message" 20
tap class android.widget.EditText; sleep 1; adb shell input text "keepthistext"; tap content-desc Send; sleep 2
adb shell am force-stop $app
if adb install -r out/otherkey.apk; then fail "Another key could update the app"; else echo "Another key was refused"; fi
adb install -r out/new.apk
adb root; adb wait-for-device; sleep 5; d=/data/data/$app
open_app; wait_for "Chats" 60; tap content-desc "Mia[^\"]*"; wait_for "keepthistext" 20; shot 1-updated
tap content-desc "Open character"; wait_for "How they act" 15; find text "What they notice"; shot 2-new-parts
adb shell ls $d/no_backup | grep chats-before-4.db; adb shell dumpsys package $app | grep -m1 versionName
if adb install -r out/old.apk; then fail "An older version could be installed over it"; else echo "An older version was refused"; fi
back; back; tap content-desc Settings; wait_for "AI model" 15; find text Licenses; tap text Licenses; wait_for "ggml authors" 10; shot 3-licenses
adb logcat -d | grep -A15 "FATAL EXCEPTION" && fail "The app crashed" || true
echo "Update test passed"
