shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
# ask Atlas something in the chat: ask "text" wait name
front() { adb shell dumpsys window | grep -q "mCurrentFocus.*com.nizam.app" || { echo "Atlas was not in front, reopening"; launch 3; }; }
ask() { front; tapcls EditText; txt "$1"; tapx "Send"; pause "${2:-15}"; ui "$3"; shot "$3"; echo "asked: $1"; }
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
adb shell dumpsys jobscheduler | grep -A3 "u0a.*com.nizam.app\|JOB #.*nizam" | grep -oE "com.nizam.app/[A-Za-z.]+|tag:\S+|Enqueue time|Run time: [^ ]+" | sort | uniq -c | head -30 > jobs.txt
adb shell dumpsys alarm | grep -B1 -A3 "com.nizam.app" | grep -oE "tag=\S+|origWhen [^ ]+|type=\S+" | sort | uniq -c | head -30 > alarms.txt
adb shell dumpsys appwidget | grep -oE "provider=ComponentInfo\{com.nizam.app/[^}]+" | sort -u > widgets.txt
