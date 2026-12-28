#!/usr/bin/env bash
# Installs Navi on an emulator and checks, without any API key, that it can really see and drive the phone.
set -u
APK=$1; P=app.navinow; mkdir -p out; fails=0
shot() { adb exec-out screencap -p > "out/$1.png"; }
ask() { # name, argument, timeout
  adb logcat -c; adb shell "am broadcast -n $P/.TestHooks --es do '$1' --es arg '$2'" > /dev/null
  for _ in $(seq "$3"); do sleep 1; adb logcat -d -s NaviTest:I | grep -q "$1 =>" && break; done
  sleep 1; adb logcat -d -s NaviTest:I | sed 's/^.*NaviTest: //' > out/last.txt; cat out/last.txt >> out/log.txt
}
hook() { # name, argument, expected pattern, timeout, how many times to ask before giving up
  for _ in $(seq "${5:-1}"); do ask "$1" "$2" "${4:-30}"; grep -qE "$3" out/last.txt && break; sleep 1; done
  if grep -qE "$3" out/last.txt; then echo "PASS  $1 $2"; else echo "FAIL  $1 $2"; head -c 3000 out/last.txt; echo "-- before"; tail -n 45 out/log.txt | cut -c1-160; adb logcat -d -b crash | grep -E "Process:|Exception|Error" | head -5; fails=$((fails+1)); fi
}
# Touches a text of the app itself. Its water never stops moving, so uiautomator cannot be used: positions, in thousandths.
press() { adb shell input tap $((W*$1/1000)) $((H*$2/1000)); }
# What Navi itself noted since the last mark.
mark() { N=$(($(wc -l < out/navi.txt)+1)); }
note() { tail -n "+$N" out/navi.txt | grep -qE "$1"; }
said() { for _ in $(seq "$3"); do note "$1" && break; sleep 1; done; if note "$1"; then echo "PASS  $2"; else echo "FAIL  $2"; tail -n "+$N" out/navi.txt | tail -25 | cut -c1-160; fails=$((fails+1)); fi; }
adb shell settings put global hide_error_dialogs 1
# Right after booting the emulator is too busy to say anything about the app.
calm() { for _ in $(seq 30); do read -r l _ < <(adb shell cat /proc/loadavg); echo "load $l"; [ "${l%.*}" -lt 4 ] && break; sleep 3; done; }
calm
adb install -r -g "$APK" || exit 1
# Clearing the log elsewhere can cut this reader off: it starts again.
adb logcat -c; (while sleep .2; do adb logcat -v brief -s 'Navi:*' 2> /dev/null; done) > out/navi.txt & L=$!; N=1
# Without a graphics card, preparing the very first frame can take over five seconds, and Android then says that the app does
# not respond. It is left to finish, which keeps what it prepared, and opened again.
adb shell settings put global hide_error_dialogs 0
for _ in 1 2 3 4; do
  adb shell am start -W -n $P/.MainActivity | grep -E "Status|TotalTime"; sleep 12; calm; open=0
  if adb shell dumpsys window windows | grep -q "Application Not Responding: $P"; then
    echo "NOTE  the first frame took too long, opening the app again"; sleep 10; adb shell am force-stop $P; sleep 2; continue
  fi
  open=$(adb shell dumpsys activity activities | grep -E "ResumedActivity" | grep -c "$P"); [ "$open" -gt 0 ] && break
  # Should the emulator itself have restarted, it forgot what the app is allowed to do.
  echo "NOTE  the app is no longer there, opening it again"; adb wait-for-device; adb install -r -g "$APK"
done
adb shell settings put global hide_error_dialogs 1
if [ "$open" -gt 0 ]; then echo "PASS  opens"; else echo "FAIL  opens"; fails=$((fails+1)); fi
# The nicknames come first: typed, then kept. Enter adds one, and moves on once there is nothing to add.
shot 1-setup; read -r W H < <(adb shell wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
press 500 771; sleep 2; adb shell input text Capitaine; sleep 1; adb shell input keyevent ENTER; sleep 2; shot 1b-setup-name; adb shell input keyevent ENTER; sleep 2; shot 1c-setup-key
hook names "" "names=Capitaine\[\] unsaid=true call=Capitaine"
hook key "test-key-0123456789-abcdef" "stored=true read=true"; sleep 2; shot 2-setup-voice
hook who "" "iapetus_00=false iapetus_09=false leda_00=false leda_09=false leda_14=false orus_09=true orus_10=true .*orus_14=true" 60
# The owner reads the lines, a stranger tries to slip in: Navi asks again and learns only the owner.
press 500 833; sleep 2; shot 2a-lesson
hook hear "orus_00,orus_01" "playing"; sleep 2; shot 2b-lesson; sleep 5; hook print "" "learnt=false"
hook hear "orus_02,orus_05,leda_09,orus_06,orus_11,orus_07,orus_12,orus_08,orus_13" "playing"; sleep 8; shot 2c-lesson; sleep 9; shot 2d-lesson
said "voice learnt" "learns the voice" 60; shot 2e-learnt
hook print "" "learnt=true"; hook names "" "names=Capitaine\[.*unsaid=false"; sleep 2; shot 2f-setup-control
adb shell settings put secure enabled_accessibility_services $P/$P.NaviService
adb shell settings put secure accessibility_enabled 1; sleep 4; true
hook state "" "connected=true"
hook spot "" "no_1=false no_2=false no_3=false yes_1=true yes_2=true yes_3=true yes_4=true" 60
adb shell dumpsys deviceidle whitelist +$P > /dev/null; adb shell am start -n $P/.MainActivity; sleep 4; shot 3a-setup-assist
# Its button opens a page where Navi can be chosen. Here the choice is made for the user, the way that page does it.
press 500 833; sleep 4; shot 3b-assist-page; adb shell cmd role add-role-holder android.app.role.ASSISTANT $P 0; sleep 2
who=$(adb shell cmd role get-role-holders android.app.role.ASSISTANT; adb shell settings get secure assistant)
if echo "$who" | grep -q "AssistActivity"; then echo "PASS  can be the assistant of the phone"; else echo "FAIL  can be the assistant of the phone: $who"; fails=$((fails+1)); fi
adb shell am start -n $P/.MainActivity; sleep 4; shot 3-home
# The boat of the app, held then let go: no microphone, no colours. Again: both are back.
hold() { adb shell input swipe "$1" "$2" "$1" "$2" 900; }
hold $((W/2)) $((H*385/1000)); sleep 2; hook state "" "muted=true recording=0"; shot 3c-home-muted
hold $((W/2)) $((H*385/1000)); sleep 2; hook state "" "muted=false recording=1"
# Who is slow, the app's own thread or the emulator's software graphics?
adb shell dumpsys gfxinfo $P | grep -E "Total frames|Janky frames:|50th|95th|Slow|gpu percentile" | tr -s ' ' | tr '\n' ';'; echo
hook state "" "phase=ASLEEP assistant=true"
adb shell dumpsys activity services $P | grep -E "isForeground|foregroundServiceType|types=" | head -5
adb shell input tap 975 230; sleep 2; shot 4-settings; adb shell input keyevent BACK; sleep 1

adb shell input keyevent HOME; sleep 2
hook script "open_app|Settings;tap|Network;press|back;scroll|down;done|" "Outcome\(success=true" 60; shot 5-driven
hook see "" "nodes=[1-9][0-9]*.* jpeg=[1-9]"
hook script "open_app|Settings;tap|Search;wait|;wait|;type_text|wifi;done|" "Outcome\(success=true" 60; sleep 1; shot 6-typed
sleep 3; hook see "" "wifi" 30 5
# Apps come before websites: Navi knows which ones are there. This emulator has no store: it must say so and carry on.
hook apps "" "Settings"; hook script "open_app|Vinted;open_store|Vinted;done|" "Outcome\(success=true" 40
adb logcat -d -s NaviTest:I | grep -c action | sed 's/^/actions: /'
hook overlay "LISTENING||" "shown"; sleep 4; shot 7a-listening
# Drag the square with a finger: it must follow, and its water must move.
adb shell input swipe $((W/2)) 250 $((W/3)) $((H*6/10)) 900 & D=$!; sleep .75; shot 7b-dragging; wait $D; shot 7c-dropped; sleep 1; shot 7d-moved
hook see "" "nodes="; adb pull -q /sdcard/Android/data/$P/files/see.jpg out/7-agent-view.jpg
hook overlay "LISTENING|Va sur chess.com et joue une partie|" "shown"; sleep .2; shot 8a-writing; sleep 2; shot 8-heard
hook overlay "MUTED||" "shown"; sleep 1; shot 8b-muted
hook overlay "ACTING||Lance la partie" "shown"; sleep .4; shot 9-acting
# The mouse goes and clicks; the square stays where the finger left it.
hook mouse "$((W*8/10)),$((H*3/10))" "there"; shot 9b-mouse
adb shell "am broadcast -n $P/.TestHooks --es do mouse --es arg $((W/4)),$((H*8/10))" > /dev/null & shot 9c-gliding; wait $!; sleep 1; shot 9d-there
hook overlay "ASLEEP||" "shown"; sleep 1

# A whole conversation with a stand-in for Google: heard, done on screen although Helium is saturated, told, back to sleep.
pip install -q --break-system-packages aiohttp; python3 scripts/fake-google.py 8899 > out/google.txt 2>&1 & G=$!
for _ in $(seq 40); do curl -s -o /dev/null http://127.0.0.1:8899/ && break; sleep .5; done
adb shell am force-stop com.android.settings # it would reopen where the last test scrolled
adb reverse tcp:8899 tcp:8899; adb shell input keyevent HOME; sleep 1
hook talk 8899 "restarted=true"; hook wake "" "awake"
for n in 1 2 3 4 5 6; do shot "a$n-talk"; sleep 1.2; done
for _ in $(seq 40); do grep -q "VOICE told" out/google.txt && break; sleep 1; done; shot a7-told
expect() { if grep -qE "$1" out/google.txt; then echo "PASS  google: $1"; else echo "FAIL  google: $1"; fails=$((fails+1)); fi; }
expect "VOICE models/gemini-4-live key True"; expect "VOICE heard the microphone"; expect "VOICE tool answer .*Started"
expect "HELIUM key True image True"; expect "AGENT image True -> tap"; expect "AGENT image True -> done"; expect "VOICE told: .*C'est ouvert"
sleep 12; hook state "" "phase=ASLEEP assistant=true"

# Only the owner wakes Navi. Then Google stays silent: Navi must let a long sentence finish, say it did not understand, and stay.
state() { adb logcat -c; adb shell "am broadcast -n $P/.TestHooks --es do state" > /dev/null; sleep 1; adb logcat -d -s NaviTest:I | grep -oE "phase=[A-Z]+"; }
mark; hook hear "leda_00,iapetus_00" "playing"; said "voice -?0" "hears a stranger say Navi now" 8; sleep 3; hook state "" "phase=ASLEEP assistant=true"
rest() { for _ in $(seq 25); do state | grep -q ASLEEP && break; sleep 1; done; }
# The nickname, said by someone else, then by the owner in the same breath as the request: only the request is left.
hook called "orus_12,orus_14" "orus_12=true.*orus_14=true"
mark; hook hear "leda_14" "playing"; said "called: " "hears a stranger say the nickname" 12; sleep 3; hook state "" "phase=ASLEEP assistant=true"
mark; hook hear "orus_14" "playing"; said "called: " "hears the nickname" 12; hook state "" "phase=LISTENING.*text=\|Ouvre la" 30 8; shot b0-nickname; rest
# The words are written while they are said: the sentence starts at 2.7 s and "page réseau" is said about four seconds later.
mark; hook hear "orus_00,orus_10" "playing"; (sleep 3; shot b1-owner) & hook text "Je voudrais que tu;param.tres du t.l.phone.*page r.seau" "all=true"; cat out/last.txt; shot b1-text
said "says again" "says it did not understand" 25; shot b2-again
sleep 2; hook state "" "phase=(LISTENING|SPEAKING)"
rest; hook state "" "phase=ASLEEP assistant=true"
# Whatever calls the assistant of the phone calls Navi: first the way Android does it, then the power button itself, held.
adb shell input keyevent KEYCODE_ASSIST; hook state "" "phase=LISTENING" 30 5; shot b3-assist; rest
adb shell settings put global power_button_long_press 5; adb shell input keyevent --longpress KEYCODE_POWER; hook state "" "phase=LISTENING" 30 5; shot b4-power; rest
# The square held, then let go: Android itself no longer sees Navi listening. Again, and the conversation goes on.
hook square "" "at [0-9]"; read -r _ _ _ X Y < <(grep "square =>" out/last.txt); echo "square at $X $Y"
hook wake "" "awake"; sleep 1.5; hold $X $Y; sleep 1; hook state "" "phase=MUTED.* muted=true recording=0"; shot c1-muted
sleep 12; hook state "" "phase=MUTED.* muted=true recording=0"; adb shell cmd statusbar expand-notifications; sleep 2; shot c2-notification; adb shell cmd statusbar collapse; sleep 1
hold $X $Y; sleep 2; hook state "" "phase=(LISTENING|THINKING|SPEAKING).* muted=false"; shot c3-back
rest; hook state "" "phase=ASLEEP"
hook memory "" "total="; cat out/last.txt
# No network at all: it says that too.
kill $G; adb reverse --remove-all; mark; hook wake "" "awake"; said "says offline" "says there is no connection" 20
# A refused key is said aloud by the phone's own voice.
adb shell am start -n $P/.MainActivity > /dev/null; sleep 2; shot c4-home; mark; hook refused "" "asked"; said "phone voice: true" "the phone can speak by itself" 15
kill $L; echo "-- navi"; cut -c1-150 out/navi.txt | tail -60
cat out/google.txt

# The boat must survive a crash of the service process and come back by itself.
adb shell am kill $P; adb logcat -d -b crash | grep -A25 "$P" | head -60 | tee out/crash.txt
[ -s out/crash.txt ] && fails=$((fails+1))
adb logcat -d -v brief *:W | grep -iE "navi|sherpa" | tail -40 > out/warnings.txt
adb logcat -d -b events | grep -E "am_anr|am_crash|am_proc_died" | grep "$P" | cut -c1-300
if adb logcat -d -b events | grep "am_anr" | grep -q "$P"; then
  adb root > /dev/null; sleep 3
  for f in $(adb shell ls /data/anr | tr -d '\r'); do echo "-- $f"; adb shell cat "/data/anr/$f" | grep -E -A28 '^"(main|RenderThread)"' | cut -c1-150 | head -60; done
fi
echo "failures: $fails"; exit $fails
