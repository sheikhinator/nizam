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
ask "show me your wonders" 6 01-wonders
swipe 270 700 270 300; shot 01b-wonders-more
ask "walk inside your mind" 6 02-mind
swipe 200 500 380 520; shot 02b-mind-turned
ask "living being" 6 03-being
ask "interpreter" 5 04-interpreter
ask "give you a body" 5 05-car-kit
ask "car remote" 5 06-car-pad
ask "pack your soul" 12 07-soul
ask "legacy" 5 08-legacy
ask "my day as a song" 25 09-song
ask "company report" 5 10-company
ask "our language" 5 11-language
ask "play the show" 5 12-show
ask "simulate: quitting my job to start a business" 20 13-simulate
ask "council: should I learn Chinese" 20 14-council
ask "upgrade yourself" 6 15-upgrade
ask "open the doorway" 8 16-doorway
for f in 01-wonders 02-mind 03-being 04-interpreter 05-car-kit 06-car-pad 07-soul 08-legacy 09-song 10-company 11-language 12-show 13-simulate 14-council 15-upgrade 16-doorway; do echo "== $f"; said $f | tail -10; done
crashes; logs 500
