#!/usr/bin/env bash
# Installs Navi on an emulator and checks, without any API key, that it can really see and drive the phone.
set -u
APK=$1; P=app.navinow; mkdir -p out; fails=0
shot() { adb exec-out screencap -p > "out/$1.png"; }
hook() { # name, argument, expected pattern, timeout
  adb logcat -c; adb shell "am broadcast -n $P/.TestHooks --es do '$1' --es arg '$2'" > /dev/null
  for _ in $(seq "${4:-30}"); do sleep 1; adb logcat -d -s NaviTest:I | grep -q "$1 =>" && break; done
  sleep 1; adb logcat -d -s NaviTest:I | sed 's/^.*NaviTest: //' > out/last.txt; cat out/last.txt >> out/log.txt
  if grep -qE "$3" out/last.txt; then echo "PASS  $1 $2"; else echo "FAIL  $1 $2"; head -c 3000 out/last.txt; fails=$((fails+1)); fi
}
adb install -r -g "$APK" || exit 1
adb shell am start -W -n $P/.MainActivity; sleep 5; shot 1-setup
hook key "test-key-0123456789-abcdef" "stored=true read=true"; sleep 2; shot 2-setup-control
adb shell settings put secure enabled_accessibility_services $P/$P.NaviService
adb shell settings put secure accessibility_enabled 1; sleep 4; true
hook state "" "connected=true"
hook spot "" "no_1=false no_2=false no_3=false yes_1=true yes_2=true yes_3=true yes_4=true" 60
adb shell dumpsys deviceidle whitelist +$P > /dev/null; adb shell am start -n $P/.MainActivity; sleep 4; shot 3-home
hook state "" "phase=ASLEEP assistant=true"
adb shell dumpsys activity services $P | grep -E "isForeground|foregroundServiceType|types=" | head -5
adb shell input tap 975 230; sleep 2; shot 4-settings; adb shell input keyevent BACK; sleep 1

adb shell input keyevent HOME; sleep 2
hook script "open_app|Settings;tap|Network;press|back;scroll|down;done|" "Outcome\(success=true" 60; shot 5-driven
hook see "" "nodes=[1-9][0-9]*.* jpeg=[1-9]"
hook script "open_app|Settings;tap|Search;wait|;wait|;type_text|wifi;done|" "Outcome\(success=true" 60; sleep 1; shot 6-typed
sleep 2; hook see "" "wifi"
hook overlay "LISTENING||" "shown"; sleep 4; shot 7a-listening
# Drag the square with a finger: it must follow, and its water must move.
read -r W H < <(adb shell wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
adb shell input swipe $((W/2)) 250 $((W/3)) $((H*6/10)) 900 & sleep .75; shot 7b-dragging; wait; shot 7c-dropped; sleep 1; shot 7d-moved
hook see "" "nodes="; adb pull -q /sdcard/Android/data/$P/files/see.jpg out/7-agent-view.jpg
hook overlay "LISTENING|Va sur chess.com et joue une partie|" "shown"; sleep 2; shot 8-heard
hook overlay "ACTING||Lance la partie" "shown"; sleep .4; shot 9-acting; sleep 1; shot 9b-acting
hook overlay "ASLEEP||" "shown"; sleep 1

# The boat must survive a crash of the service process and come back by itself.
adb shell am kill $P; adb logcat -d -b crash | grep -A25 "$P" | head -60 | tee out/crash.txt
[ -s out/crash.txt ] && fails=$((fails+1))
adb logcat -d -v brief *:W | grep -iE "navi|sherpa" | tail -40 > out/warnings.txt
echo "failures: $fails"; exit $fails
