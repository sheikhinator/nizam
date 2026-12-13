# Steps for the cloud phone. Picture coordinates are half the phone's pixels (pictures are 540 wide).
P=com.nizam.app
S=2
shot() { adb exec-out screencap -p > "/tmp/$1.png" && convert "/tmp/$1.png" -resize 50% -quality 80 "$1.jpg" && echo "shot $1"; }
tap() { adb shell input tap $(( $1 * S )) $(( $2 * S )); sleep "${3:-1.2}"; }
hold() { adb shell input swipe $(( $1 * S )) $(( $2 * S )) $(( $1 * S )) $(( $2 * S )) 900; sleep 1; }
swipe() { adb shell input swipe $(( $1 * S )) $(( $2 * S )) $(( $3 * S )) $(( $4 * S )) ${5:-350}; sleep 1; }
up() { swipe 270 900 270 400; }
down() { swipe 270 400 270 900; }
txt() { adb shell input text "$(printf '%s' "$1" | sed -e 's/ /%s/g' -e "s/'/\\\\'/g" -e 's/[()&<>;|?*"]/\\&/g')"; sleep 0.6; }
key() { case "$1" in back) k=4;; enter) k=66;; home) k=3;; del) k=67;; recents) k=187;; tab) k=61;; *) k=$1;; esac; adb shell input keyevent $k; sleep 1; }
pause() { sleep "$1"; }
# screen text: every node with text or a label, its bounds in picture coordinates
ui() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml "/tmp/u.xml" >/dev/null 2>&1
  python3 - "${1:-ui}" <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8',errors='ignore').read()
out=[]
for m in re.finditer(r'<node ([^>]*)',x):
    a=dict(re.findall(r'(\S+)="([^"]*)"',m.group(1)))
    t=a.get('text','') or a.get('content-desc','')
    b=re.findall(r'\d+',a.get('bounds',''))
    if not t and a.get('clickable')!='true': continue
    if len(b)<4: continue
    x1,y1,x2,y2=[int(v)//2 for v in b]
    out.append(f"{t[:90]!r} c={a.get('clickable','f')[0]} s={a.get('scrollable','f')[0]} [{(x1+x2)//2},{(y1+y2)//2}] {x2-x1}x{y2-y1} {a.get('package','').split('.')[-1]}")
open(sys.argv[1]+'.txt','w').write('\n'.join(out))
print(f"ui {sys.argv[1]}: {len(out)} nodes")
PY
}
# tap the first node whose text or label contains $1 (case-insensitive); $2 = which match (1 = first)
tapt() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  c=$(python3 - "$1" "${2:-1}" <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8',errors='ignore').read(); q=sys.argv[1].lower(); n=int(sys.argv[2]); hits=[]
for m in re.finditer(r'<node ([^>]*)',x):
    a=dict(re.findall(r'(\S+)="([^"]*)"',m.group(1)))
    t=(a.get('text','')+' '+a.get('content-desc','')).lower()
    if q in t:
        b=[int(v) for v in re.findall(r'\d+',a['bounds'])]; hits.append(f"{(b[0]+b[2])//2} {(b[1]+b[3])//2}")
print(hits[n-1] if len(hits)>=n else "")
PY
)
  if [ -n "$c" ]; then adb shell input tap $c; echo "tapt '$1' at $c"; sleep "${3:-1.2}"; else echo "tapt '$1': NOT FOUND"; fi
}
logs() { adb logcat -d -v time -t "${1:-300}" | grep -v -E "ImeTracker|Choreographer|chatty|TranScroll" > "logs${2:-}.txt"; echo "logs saved"; }
crashes() { adb logcat -d -b crash > crash.txt; wc -l crash.txt; }
clearlogs() { adb logcat -c; }
launch() { adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep "${1:-4}"; }
ash() { adb shell "$@"; }
# install the newest Atlas release over the one on the phone
update() { T=$(gh release list --repo "$REPO" --limit 1 --json tagName --jq '.[0].tagName'); rm -f /tmp/A/Atlas.apk; gh release download "$T" --repo "$REPO" --pattern Atlas.apk --dir /tmp/A --clobber && adb install -r /tmp/A/Atlas.apk && echo "updated to $T"; }
