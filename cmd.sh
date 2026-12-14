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
launch 8; allow; hidekb
ask2 "open the doorway" 12 m01-doorway
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
ADDR=$(grep -o 'https://atlas-relay[^ "&]*/door/' /tmp/u.xml | tail -1)
PW=$(grep -o 'Password: [*]*[a-z0-9]*' /tmp/u.xml | tail -1 | sed 's/.*: [*]*//')
grep -o 'text="[^"]*doorway[^"]*"' /tmp/u.xml | sed 's#[0-9a-f]\{48\}#KEY#g' | cut -c1-200
echo "addr=${ADDR:0:60}... pw_len=${#PW}"
J=/tmp/jar; rm -f $J
echo "--- login page"; curl -s -c $J -b $J "$ADDR" | head -c 400; echo
echo "--- wrong password"; curl -s -o /dev/null -w "%{http_code}\n" -c $J -b $J --data-urlencode "password=wrong" "$ADDR"
echo "--- right password"; curl -s -o /dev/null -w "%{http_code} %{redirect_url}\n" -c $J -b $J --data-urlencode "password=$PW" "$ADDR" | sed 's#[0-9a-f]\{48\}#KEY#'
echo "--- home"; curl -s -c $J -b $J "${ADDR}home" | head -c 700; echo
echo "--- chat page"; curl -s -c $J -b $J "${ADDR}chat" | head -c 200; echo
echo "--- send from browser"; curl -s -c $J -b $J -H 'Content-Type: application/json' -d '{"text":"Hello from the doorway on my laptop"}' "${ADDR}api/send"; echo
pause 20
echo "--- messages"; curl -s -c $J -b $J "${ADDR}api/msgs?after=0" | python3 -c "import sys,json; d=json.load(sys.stdin); [print(('ME ' if m['me'] else 'AT ')+m['text'][:120].replace(chr(10),' ')) for m in d['msgs'][-6:]]"
echo "--- no cookie"; curl -s -o /dev/null -w "%{http_code}\n" "${ADDR}home"
front; hidekb; bottom; ui m02; shot m02-after-web
said m02 | tail -12
ask2 "close the doorway" 4 m03-closed
echo "--- after close"; curl -s -o /dev/null -w "%{http_code}\n" "$ADDR"
crashes
