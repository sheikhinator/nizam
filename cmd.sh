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
hidekb() { adb shell dumpsys input_method | grep -q "mInputShown=true" && key back; true; }
bottom() { for i in 1 2 3 4 5 6; do adb shell input swipe 540 1500 540 400 150; sleep 0.4; done; sleep 1; }
ask2() { front; tapcomposer; txt "$1"; tapx "Send"; hidekb; pause "${2:-15}"; bottom; ui "$3"; shot "$3"; echo "asked: $1"; }
adb shell cmd uimode night no
launch 8; allow; hidekb
tapx "Skip" 2; pause 2
ask "company work now" 240 31-company
hidekb; bottom; shot 32-bottom; ui 32-bottom
swipe 270 700 270 300; shot 33-scrolled-up
swipe 270 300 270 800; shot 34-scrolled-down
bottom; tapx "Open" 4; shot 35-open; ui 35-open
swipe 270 800 270 300; shot 36-open-scrolled
key back; pause 2; shot 37-after-back
tapx "Open" 4; tapx "Close" 2; shot 38-after-close
crashes; logs 400
