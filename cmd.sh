shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
# ask Atlas something in the chat: ask "text" wait name
front() { adb shell dumpsys window | grep -q "mCurrentFocus.*com.nizam.app" || { echo "Atlas was not in front, reopening"; launch 3; }; }
ask() { front; tapcomposer; txt "$1"; tapx "Send"; pause "${2:-15}"; ui "$3"; shot "$3"; echo "asked: $1"; }
# just the newest chat lines
said() { tail -n +1 "$1.txt" | grep -v -E "^'' |Menu|Connected apps|Speak|Talk with Atlas|More' |Report a problem|Show what's live|Fajr|Dhuhr|Asr|Maghrib|Isha|&#" ; }
# tap the node whose text or label is exactly $1
tapx() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  c=$(python3 - "$1" <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8',errors='ignore').read(); q=sys.argv[1].lower()
for m in re.finditer(r'<node ([^>]*)',x):
    a=dict(re.findall(r'(\S+)="([^"]*)"',m.group(1)))
    if a.get('text','').strip().lower()==q or a.get('content-desc','').strip().lower()==q:
        b=[int(v) for v in re.findall(r'\d+',a['bounds'])]; print(f"{(b[0]+b[2])//2} {(b[1]+b[3])//2}"); break
PY
)
  if [ -n "$c" ]; then adb shell input tap $c; echo "tapx '$1'"; sleep "${2:-1}"; else echo "tapx '$1': NOT FOUND"; fi
}
tapcls() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  c=$(python3 - "$1" <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8',errors='ignore').read()
for m in re.finditer(r'<node ([^>]*)',x):
    a=dict(re.findall(r'(\S+)="([^"]*)"',m.group(1)))
    if sys.argv[1] in a.get('class',''):
        b=[int(v) for v in re.findall(r'\d+',a['bounds'])]; print(f"{(b[0]+b[2])//2} {(b[1]+b[3])//2}"); break
PY
)
  if [ -n "$c" ]; then adb shell input tap $c; sleep 0.7; else echo "no $1 on screen"; fi
}
txt() { adb shell input text "$(printf '%s' "$1" | sed -e 's/ /%s/g' -e "s/'/\\\\'/g" -e 's/[()&<>;|?*"]/\\&/g')"; sleep $(( ${#1} / 12 + 1 )); }
launch() { adb shell am start -n "$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $P | tail -1)" >/dev/null 2>&1; sleep "${1:-4}"; }
tapn() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  c=$(python3 - "$1" "$2" <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8',errors='ignore').read(); q=sys.argv[1].lower(); k=int(sys.argv[2]); i=0
for m in re.finditer(r'<node ([^>]*)',x):
    a=dict(re.findall(r'(\S+)="([^"]*)"',m.group(1)))
    if a.get('text','').strip().lower()==q or a.get('content-desc','').strip().lower()==q:
        i+=1
        if i==k: b=[int(v) for v in re.findall(r'\d+',a['bounds'])]; print(f"{(b[0]+b[2])//2} {(b[1]+b[3])//2}"); break
PY
)
  if [ -n "$c" ]; then adb shell input tap $c; echo "tapn '$1' $2"; sleep "${3:-1}"; else echo "tapn '$1' $2: NOT FOUND"; fi
}

# the chat's own message box: the lowest text box on screen
tapcomposer() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  c=$(python3 - <<'PY'
import re
x=open('/tmp/u.xml',encoding='utf8',errors='ignore').read(); best=None
for m in re.finditer(r'<node ([^>]*)',x):
    a=dict(re.findall(r'(\S+)="([^"]*)"',m.group(1)))
    if 'EditText' in a.get('class',''):
        b=[int(v) for v in re.findall(r'\d+',a['bounds'])]
        if best is None or b[1]>best[1]: best=b
if best: print(f"{(best[0]+best[2])//2} {(best[1]+best[3])//2}")
PY
)
  [ -n "$c" ] && adb shell input tap $c && sleep 0.7
}
allow() { for w in "Allow" "While using the app" "Don't allow"; do tapx "$w" 1; done; }
clearlogs
launch 8; allow; pause 3; allow
ui f00; shot 00-open
said f00 | tail -15
ask "Atlas, status" 6 01-status
ask "humour to 70%" 5 02-humour-dial
ask "honesty to 50%" 5 03-honesty-is-fixed
ask "are you human?" 5 04-are-you-human
ask "mission: find the best free AI models that run on phones" 5 05-mission
ask "thanks yaar, that's perfect" 40 06-thanks
ask "I have an interview tomorrow" 40 07-interview
ask "your memories" 5 08-memories-with-feeling
ask "you can use the battery sense" 5 09-senses
ask "show your mind log" 6 10-mind-log
ask "Atlas, status" 6 11-status-after
for f in f00 01-status 02-humour-dial 03-honesty-is-fixed 04-are-you-human 05-mission 06-thanks 07-interview 08-memories-with-feeling 09-senses 10-mind-log 11-status-after; do echo "== $f"; said $f | tail -8; done
crashes; logs 400
QUIT() { :; }
QUIT
