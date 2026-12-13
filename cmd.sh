shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
# ask Atlas something in the chat: ask "text" wait name
front() { adb shell dumpsys window | grep -q "mCurrentFocus.*com.nizam.app" || { echo "Atlas was not in front, reopening"; launch 3; }; }
ask() { front; tap 241 1121 0.6; txt "$1"; tapt "Send" 1 0.4; pause "${2:-15}"; ui "$3"; shot "$3"; echo "asked: $1"; }
# just the newest chat lines
said() { tail -n +1 "$1.txt" | grep -v -E "^'' |Menu|Connected apps|Speak|Talk with Atlas|More' |Report a problem|Show what's live|Fajr|Dhuhr|Asr|Maghrib|Isha|&#" ; }
key home
launch 4
ask "Prayer times" 15 f1
ask "add a task to call the bank tomorrow morning" 12 f2
ask "What can you do?" 25 f3
ask "how much did I spend this month" 20 f4
logs 600 f
