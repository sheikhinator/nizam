shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
# ask Atlas something in the chat: ask "text" wait name
ask() { tap 241 1121 0.6; txt "$1"; tapt "Send" 1 0.4; key back; pause "${2:-15}"; ui "$3"; shot "$3"; echo "asked: $1"; }
# just the newest chat lines
said() { tail -n +1 "$1.txt" | grep -v -E "^'' |Menu|Connected apps|Speak|Talk with Atlas|More' |Report a problem|Show what's live|Fajr|Dhuhr|Asr|Maghrib|Isha|&#" ; }
ask "Prayer times" 15 f1
ask "add a task to call the bank tomorrow morning" 12 f2
ask "What can you do?" 25 f3
ask "how much did I spend this month" 20 f4
logs 600 f
