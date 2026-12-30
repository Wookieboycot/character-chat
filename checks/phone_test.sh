#!/bin/bash
# Uses the app on a test phone: writes a text, waits for the reply, and checks that the memory is given back.
set -euo pipefail
app=io.github.wookieboycot.characterchat; mkdir -p screens
# Small copies of the pictures go in the log too.
pictures() { for f in $(ls -v screens/*.png); do convert "$f" -resize 360x -quality 60 small.webp && echo "PICTURE $(basename "$f" .png) $(base64 -w0 small.webp)" || true; done; }
trap 'code=$?; pictures || true; exit $code' EXIT
trap 'echo "stopped at line $LINENO: $BASH_COMMAND"' ERR
shot() { adb exec-out screencap -p > "screens/$1.png"; }
ui() { adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1 || true; adb shell cat /data/local/tmp/ui.xml; }
fail() { shot failed; ui > screens/failed.xml || true; adb logcat -d -t 2000 > screens/log.txt
  echo "system starts: $(adb shell getprop sys.system_server.start_count)"; adb logcat -b crash -d | cut -c1-240 | head -70
  echo "FAILED: $1"; ui | grep -oE '(text|content-desc)="[^"]+"' | head -60; grep -E "AndroidRuntime: [^>DUCL]|E AndroidRuntime|Process: io" screens/log.txt | tail -40; exit 1; }
wait_for() { for _ in $(seq 1 "$2"); do if ui | grep -q "$1"; then return; fi; sleep 1; done; fail "$1 never showed up"; }
where() { ui | grep -oE "$1=\"$2\"[^>]*bounds=\"\[[0-9,]*\]\[[0-9,]*\]\"" | head -1 | grep -o '\[.*\]' | tr -c '0-9' ' ' || true; }
tap() { # waits until it is there, and until it stops moving
  local b='' last='-'
  for _ in 1 2 3 4 5 6 7 8 9 10; do b=$(where "$1" "$2"); if [ -n "$b" ] && [ "$b" = "$last" ]; then break; fi; last=$b; sleep 1; done
  [ -n "$b" ] || fail "$2 isn't on the screen"; set -- $b; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
}
# Scrolls down until something is on the screen.
find() { for _ in $(seq 1 18); do if ui | grep -qE "$1=\"$2\""; then return; fi; adb shell input swipe 500 1900 500 1300 250; sleep 1; done; fail "$2 is nowhere on the page"; }
ram() { adb shell dumpsys meminfo $app | grep -m1 "TOTAL PSS" | awk '{print $3}'; }

# The home screen of a freshly started test phone often freezes for a moment. Its message would cover the app.
adb shell settings put global hide_error_dialogs 1; adb shell cmd overlay enable com.android.internal.systemui.navbar.threebutton || true; sleep 20
for _ in $(seq 1 60); do if adb shell ls /sdcard/Download > /dev/null 2>&1 && adb shell pm path android > /dev/null 2>&1; then break; fi; sleep 3; done; sleep 10; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1 || true
echo "system starts before the app: $(adb shell getprop sys.system_server.start_count)"; adb logcat -b crash -d | cut -c1-240 | head -40
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $app android.permission.POST_NOTIFICATIONS
open_app() { adb shell am start -W -n $app/.InboxActivity > /dev/null; }
back() { adb shell input keyevent KEYCODE_BACK; sleep 1; }
settings() { # the timing for replies
  echo '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="model">qwen-4b</string><boolean name="autoUpdate" value="false" /><string name="unload">WHILE_OPEN</string><string name="timing">'"$1"'</string>'"${2:-}"'</map>' > settings.xml
  adb push settings.xml /data/local/tmp/settings.xml > /dev/null; adb shell chmod 644 /data/local/tmp/settings.xml
  adb shell run-as $app sh -c "'mkdir -p shared_prefs && cp /data/local/tmp/settings.xml shared_prefs/settings.xml'"
}
open_app; wait_for "need an AI model" 90; shot 1-inbox-new
adb shell am force-stop $app
adb push tiny.gguf /data/local/tmp/tiny.gguf > /dev/null; adb shell chmod 644 /data/local/tmp/tiny.gguf
adb shell run-as $app sh -c "'mkdir -p no_backup/models && cp /data/local/tmp/tiny.gguf no_backup/models/qwen-4b.gguf'"
settings "how=NOW;most=1;combine=1"
adb shell cmd connectivity airplane-mode enable || echo "(no airplane mode here)"
open_app; wait_for Chats 20; tap content-desc "Mia[^\"]*"; wait_for "resting until you text" 30; empty=$(ram); adb shell dumpsys meminfo $app | sed -n "/App Summary/,/TOTAL SWAP/p" > before.txt
tap class android.widget.EditText; sleep 1; adb shell input text "hey%sare%syou%sup"
tap content-desc Send; wait_for '"online"' 90; sleep 1; back; shot 2-chat
loaded=$(ram)

# Things you ask for are remembered right away, and can be taken back.
tap class android.widget.EditText; sleep 1; adb shell input text "remember%sthat%si%swork%ssaturdays"; tap content-desc Send; wait_for "will remember: [iI] work" 20; sleep 1; back; shot 2-remember
tap content-desc "Don.*remember this"; sleep 1; if ui | grep -q "will remember"; then fail "Undo didn't work"; fi
wait_for '"online"' 90
tap class android.widget.EditText; sleep 1; adb shell input text "call%sme%sSam"; tap content-desc Send; wait_for "wants to be called Sam" 20; wait_for '"online"' 90; back
tap content-desc "Open character"; wait_for "How they act" 15; find text "What they remember"; tap text "What they remember"; wait_for "Wants to be called Sam" 15; wait_for "been read yet" 5; shot 2-notebook
tap text "Learn from the chat now"; wait_for "Everything is already read" 120; tap content-desc "Pin: .*Sam"; wait_for Pinned 10; shot 2-notebook-pinned
back; back; wait_for "Text message" 15

# What a character may notice.
tap content-desc "Open character"; wait_for "How they act" 15; find text "What they notice"; tap text "What they notice"; wait_for "Everything here is off" 15; shot 2-notices
tap text "Weather"; wait_for "The weather now" 15; tap text "The weather now"; sleep 1; adb shell input text "40%sdegrees%sand%sraining"; tap text "(Save|SAVE)"; wait_for "degrees and raining" 10; shot 2-weather
back; wait_for "Now: 4" 15; find text "Add an app"; tap text "Add an app"; wait_for "Pick an app" 20; shot 2-pick-app; back; back; back; wait_for "Text message" 15

# A new character, made from the questions.
back; tap content-desc "New character"; sleep 1; tap text "Make a new character"; wait_for "their name" 15
tap content-desc "What[^\"]*their name.?"; sleep 1; adb shell input text "Captain%sRye"
tap content-desc "Who are they[^\"]*"; sleep 1; adb shell input text "a%sretired%spirate%swho%sruns%sa%sbakery"; back; shot 3-new-character
find text Create; shot 4-new-character-end
tap text Create; wait_for "Captain Rye" 15
tap content-desc "Colors and background"; wait_for "Color 5" 15; tap content-desc "Color 5"; sleep 2; find text Soft; tap text Soft; sleep 1; shot 5-look
back; tap content-desc "Open character"; wait_for "How they act" 15; shot 6-character
find text "When and how much they reply"; tap text "When and how much they reply"; wait_for "Same as everyone" 15; tap text "Same as everyone"; sleep 1; tap text "Like a real person"; sleep 1; shot 7-timing
back; back; wait_for "Captain Rye" 15
tap class android.widget.EditText; sleep 1; adb shell input text "ahoy"; tap content-desc Send; wait_for "will reply around" 20; back; shot 8-waiting
back; wait_for "Chats" 15; shot 9-inbox
tap content-desc Settings; wait_for "AI model" 15; shot 10-settings; back
adb shell cmd uimode night yes; sleep 4; wait_for Chats 20; tap text Mia; wait_for "Mia" 15; shot 11-dark

adb shell input keyevent KEYCODE_HOME; sleep 6
after=$(ram); echo "RAM: $loaded KB loaded, $after KB after leaving, $empty KB before the first load"; adb shell dumpsys meminfo $app | sed -n "/App Summary/,/TOTAL SWAP/p" > after.txt; paste before.txt after.txt | tr -d "\r"
adb shell run-as $app cat /proc/$(adb shell pidof $app | tr -d "\r")/smaps 2>/dev/null | awk '/^[0-9a-f]+-[0-9a-f]+ /{n=$6} /^Pss:/{s[n]+=$2} END{for(k in s) if(s[k]>1500) print s[k], k}' | sort -rn | head -14 || true
[ "$after" -lt $((empty + 60000)) ] || fail "Some of the model's memory was kept"
[ "$after" -lt "$loaded" ] || fail "The memory wasn't given back"

# A reply that is due while the app is closed and its process is gone.
adb shell am force-stop $app; settings "how=DELAY;from=1;to=1;most=1;combine=1"
open_app; wait_for Chats 20; tap text Mia; wait_for "Mia" 15; tap class android.widget.EditText; sleep 1; adb shell input text "text%sme%slater"; tap content-desc Send; wait_for "will reply around" 20
adb shell input keyevent KEYCODE_HOME; sleep 3; adb shell am kill $app; sleep 1
adb shell pidof $app > /dev/null && echo "(Android kept the app in memory)"
for _ in $(seq 1 50); do if adb shell dumpsys notification --noredact | grep -q "android.title=String (Mia)"; then found=1; break; fi; sleep 5; done
[ "${found:-}" ] || { adb shell dumpsys jobscheduler $app | head -60; fail "The reply never came while the app was closed"; }
adb shell cmd statusbar expand-notifications; sleep 2; shot 12-notification; adb shell cmd statusbar collapse
# A notification from a chosen app makes a character text first. One with a sign-in code must not even be saved.
adb shell am force-stop $app; settings "how=NOW;most=1;combine=1;first=1;firstFrom=1;firstTo=2;rest=0"
db() { rm -f chats.db*; for f in chats.db chats.db-wal chats.db-journal; do adb exec-out run-as $app cat databases/$f > $f 2> /dev/null || true; [ -s $f ] && ! grep -q "No such file" $f || rm -f $f; done; }
db; python3 checks/allow_app.py chats.db com.android.shell
adb push chats.db /data/local/tmp/chats.db > /dev/null; adb shell chmod 644 /data/local/tmp/chats.db
adb shell run-as $app sh -c "'rm -f databases/chats.db*; cp /data/local/tmp/chats.db databases/chats.db'"
adb shell cmd notification allow_listener $app/$app.NoticeService
open_app; wait_for Chats 20; adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell "cmd notification post -t Shop codes 'Your verification code is 482913'"; adb shell "cmd notification post -t Sam texts 'want to get tacos later'"
for _ in $(seq 1 60); do db; if python3 checks/allow_app.py chats.db check; then texted=1; break; fi; sleep 5; done
[ "${texted:-}" ] || { python3 checks/allow_app.py chats.db show; adb shell dumpsys jobscheduler $app | head -40; fail "The notification didn't start a text"; }
# The app lock, with a PIN.
# Android starts the notification reader again by itself, which could be before the settings are there.
adb shell cmd notification disallow_listener $app/$app.NoticeService; sleep 2
adb shell am force-stop $app; settings "how=NOW;most=1;combine=1" '<boolean name="lock" value="true" /><int name="lockAfter" value="0" /><int name="dark" value="1" /><boolean name="black" value="true" />'
adb shell locksettings set-pin 1234; adb shell cmd uimode night no; sleep 2
unlock() { sleep 4; adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; }
open_app; sleep 3; if ui | grep -q "New character"; then fail "The app opened without unlocking"; fi
unlock; wait_for "New character" 20; sleep 3; shot 14-unlocked-black
[ "$(convert screens/14-unlocked-black.png -crop 1x1+540+1500 -depth 8 -format "%[hex:p{0,0}]" info: | cut -c1-6)" = 000000 ] || fail "The inbox didn't turn black"
adb shell input keyevent KEYCODE_HOME; sleep 2; open_app; sleep 3; if ui | grep -q "New character"; then fail "The app didn't lock again"; fi
back; back; sleep 1; open_app; sleep 3; shot 15-locked; if ui | grep -q "New character"; then fail "Going back got around the lock"; fi
adb shell locksettings clear --old 1234

# A backup, brought back on a phone where the app starts from nothing.
adb shell am force-stop $app; settings "how=NOW;most=1;combine=1" '<int name="dark" value="1" /><boolean name="black" value="true" /><string name="birthday">3-14</string>'
secret() { tap content-desc "Password"; sleep 1; adb shell input text "testpassword"; if [ "$1" = twice ]; then tap content-desc "Password again"; sleep 1; adb shell input text "testpassword"; fi; adb shell input keyevent KEYCODE_ESCAPE; sleep 1; tap text "(Continue|CONTINUE)"; }
open_app; wait_for Chats 20; tap content-desc Settings; wait_for "AI model" 15; find text "Save a backup"; tap text "Save a backup"; secret twice
sleep 4; shot 16-save-backup; tap text "(Save|SAVE)"; wait_for "Your backup is saved" 60; shot 17-backup-saved
adb shell pm clear $app; open_app; wait_for Chats 30; if ui | grep -q "Captain Rye"; then fail "The app wasn't empty"; fi
tap content-desc Settings; wait_for "AI model" 15; find text "Bring back a backup"; tap text "Bring back a backup"; sleep 4
if ! ui | grep -q 'text="character-chat-'; then tap content-desc "Show roots"; sleep 2; tap text "Downloads"; sleep 3; fi
shot 18-pick-backup; tap text "character-chat-[^\"]*"; wait_for "This replaces the chats" 15; tap text "(Continue|CONTINUE)"; sleep 2; secret once
wait_for "Captain Rye" 60; sleep 3; shot 19-restored
[ "$(convert screens/19-restored.png -crop 1x1+540+1500 -depth 8 -format "%[hex:p{0,0}]" info: | cut -c1-6)" = 000000 ] || fail "The settings didn't come back"
tap text Mia; wait_for "Text message" 15; tap content-desc "Open character"; wait_for "How they act" 15; find text "What they remember"; tap text "What they remember"; wait_for "Wants to be called Sam" 15; back; back; back
tap content-desc Settings; wait_for "AI model" 15; tap text "Weather and phone info"; wait_for "March 14" 15
# Clearing the app also removed the model and the permission for notifications, and the last part needs both.
adb shell pm grant $app android.permission.POST_NOTIFICATIONS
adb shell run-as $app sh -c "'mkdir -p no_backup/models && cp /data/local/tmp/tiny.gguf no_backup/models/qwen-4b.gguf'"

adb logcat -d | grep -A15 "FATAL EXCEPTION" && fail "The app crashed" || true
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 37 ]; then
  adb shell am memory-limiter status | head -20
  # Android closes the app for its memory use, and the app has to notice that the next time.
  adb shell am force-stop $app; settings "how=NOW;most=1;combine=1"; adb shell run-as $app sed -i "'s/WHILE_OPEN/AFTER_LEAVING/'" shared_prefs/settings.xml
  open_app; wait_for Chats 20; tap text Mia; wait_for "Mia" 15; tap class android.widget.EditText; sleep 1; adb shell input text "one%smore"; tap content-desc Send; wait_for '"online"' 90
  adb shell am memory-limiter manual "$(adb shell pidof $app | tr -d '\r')" 20 || true; sleep 8
  adb shell pidof $app > /dev/null && echo "(this phone doesn't enforce the limit)" || { open_app; wait_for "used a lot of memory" 20; shot 13-memory-note; }
fi
echo "Phone test passed"
