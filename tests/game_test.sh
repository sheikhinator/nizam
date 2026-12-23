#!/bin/bash
# Runs on a virtual Android phone (GitHub Actions): opens the menu, then starts a free homebrew
# test program (pspautotests' cube demo) the way a game starts, and checks that pictures come out.
# No Sony files and no commercial games are used.
set -u
APK="$1"; GAME="$2"; OUT=device-results
PKG=com.sheikh.orbit
mkdir -p "$OUT"
fail=0
shot() { adb exec-out screencap -p > "$OUT/$1.png" || true; }
dump() {
  echo "--- crash.txt:"; adb shell "run-as $PKG sh -c 'head -c 3000 files/crash.txt'" 2>&1
  echo "--- play-status:"; adb shell "run-as $PKG sh -c 'cat files/play-status.txt'" 2>&1
  echo "--- psp-log.txt:"; adb shell "run-as $PKG sh -c 'tail -n 60 files/psp-log.txt'" 2>&1
  echo "--- phone log:"; adb logcat -d | grep -E "Orbit|AndroidRuntime|DEBUG|libc|F linker|ActivityManager.*orbit" | tail -60
}
adb logcat -c
echo "=== Install and open the menu"
adb install -r -g "$APK" || { echo "FAIL install"; exit 1; }
adb shell am start -W -n $PKG/.MainActivity >/dev/null
sleep 6
shot menu
adb shell pidof $PKG >/dev/null && echo "PASS menu: the app is open" || { echo "FAIL menu: the app closed"; dump; fail=1; }

echo "=== Start the test program"
adb push "$GAME" /data/local/tmp/test.iso >/dev/null
adb shell "cat /data/local/tmp/test.iso | run-as $PKG sh -c 'cat > files/test.iso'"
adb shell am start -W -n $PKG/.MainActivity --es testGame /data/data/$PKG/files/test.iso >/dev/null
ok=0
for i in $(seq 1 60); do
  s=$(adb shell "run-as $PKG sh -c 'cat files/play-status.txt'" 2>/dev/null | tr -d '\r')
  pics=$(echo "$s" | cut -d'|' -f3)
  if [ "${pics:-0}" -gt 120 ] 2>/dev/null; then ok=1; break; fi
  if adb shell "run-as $PKG sh -c 'test -s files/crash.txt'" 2>/dev/null; then break; fi
  sleep 1
done
sleep 2
shot game
echo "status: $s"
if [ $ok = 1 ]; then echo "PASS game: the test program is drawing pictures ($pics so far)"; else echo "FAIL game: no pictures"; dump; fail=1; fi
adb shell pidof $PKG:psp >/dev/null && echo "PASS game process alive" || { echo "FAIL game process gone"; fail=1; }

echo "=== Open the game panel with back"
adb shell input keyevent KEYCODE_BACK; sleep 2; shot panel
adb shell "run-as $PKG sh -c 'cat files/play-status.txt'"
dump > "$OUT/log-memorystick.txt" 2>&1

# Taps the on-screen item whose text matches (any case), using the phone's own UI tree.
tap_text() {
  for try in 1 2 3 4 5 6; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb shell cat /sdcard/ui.xml > "$OUT/ui.xml" 2>/dev/null
    xy=$(python3 - "$1" "$OUT/ui.xml" <<'PY'
import re, sys
want = sys.argv[1].lower()
xml = open(sys.argv[2], encoding="utf-8", errors="ignore").read()
for m in re.finditer(r'<node [^>]*>', xml):
    n = m.group(0)
    t = re.search(r' text="([^"]*)"', n); d = re.search(r' content-desc="([^"]*)"', n)
    label = ((t.group(1) if t else "") or (d.group(1) if d else "")).strip().lower()
    if label == want:
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if b:
            x1, y1, x2, y2 = map(int, b.groups()); print((x1 + x2) // 2, (y1 + y2) // 2); break
PY
)
    if [ -n "$xy" ]; then adb shell input tap $xy; echo "tapped '$1' at $xy"; return 0; fi
    sleep 2
  done
  echo "could not find '$1' on screen"; return 1
}

wait_status() {   # waits for pictures from the game, or a report
  ok=0
  for i in $(seq 1 60); do
    s=$(adb shell "run-as $PKG sh -c 'cat files/play-status.txt'" 2>/dev/null | tr -d '\r')
    pics=$(echo "$s" | cut -d'|' -f3)
    if [ "${pics:-0}" -gt 120 ] 2>/dev/null; then ok=1; break; fi
    if adb shell "run-as $PKG sh -c 'test -s files/crash.txt'" 2>/dev/null; then break; fi
    sleep 1
  done
}

echo "=== Choose a games folder on the phone's storage with the phone's own picker, then start the game from it"
adb shell mkdir -p /sdcard/PSP/GAMES
adb push "$GAME" /sdcard/PSP/GAMES/cube.iso >/dev/null
adb shell am force-stop $PKG; sleep 1
adb shell "run-as $PKG sh -c 'rm -f files/play-status.txt files/crash.txt'"
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
adb shell am start -n $PKG/.MainActivity --es testPickFolder "content://com.android.externalstorage.documents/document/primary%3APSP%2FGAMES" >/dev/null
sleep 5; shot picker
picked=0
if tap_text "use this folder"; then
  sleep 3; shot picker-allow
  tap_text "allow" && picked=1
fi
sleep 3
if [ $picked = 1 ]; then echo "PASS picker: chose /sdcard/PSP/GAMES with the phone's folder picker"; else echo "FAIL picker"; fail=1; fi
adb shell am start -n $PKG/.MainActivity --ez testPlayFirst true >/dev/null
wait_status
sleep 2; shot game-from-folder
echo "status: $s"
if [ $ok = 1 ]; then echo "PASS folder game: the game from the picked folder is drawing pictures ($pics so far)"; else echo "FAIL folder game: no pictures"; dump; fail=1; fi
adb shell "run-as $PKG sh -c 'grep -m3 -E \"game file OK|game.iso\" files/psp-log.txt'"
dump > "$OUT/log-folder.txt" 2>&1

echo "=== 4K mode: 8x picture, sharp upscale filter and strong textures"
adb shell am force-stop $PKG; sleep 1
adb shell "run-as $PKG sh -c 'rm -f files/play-status.txt files/crash.txt'"
adb shell am start -W -n $PKG/.MainActivity --ez test4k true --ez testPlayFirst true >/dev/null
wait_status
sleep 2; shot game-4k
echo "status: $s"
if [ $ok = 1 ]; then echo "PASS 4K mode: the game draws in 4K mode ($pics so far)"; else echo "FAIL 4K mode: no pictures"; dump; fail=1; fi
adb shell "run-as $PKG sh -c 'grep -m4 -E \"picture buffer|sharp filter\" files/psp-log.txt'" | tee "$OUT/4k-lines.txt"
grep -q "3840x2176" "$OUT/4k-lines.txt" && echo "PASS 4K mode: picture buffer is 3840x2176" || { echo "FAIL 4K mode: not 3840x2176"; fail=1; }
grep -q "sharp filter ready" "$OUT/4k-lines.txt" && echo "PASS sharp filter: built and drawing" || { echo "FAIL sharp filter"; fail=1; }
dump > "$OUT/log-4k.txt" 2>&1
adb shell am force-stop $PKG; sleep 1
adb shell am start -W -n $PKG/.MainActivity --ez test4k false >/dev/null; sleep 3

avg_fps() {   # average frames per second over $1 seconds, from the game's own counter
  python3 - "$1" "$PKG" <<'PY'
import subprocess, sys, time
n, pkg = int(sys.argv[1]), sys.argv[2]; vals = []
for _ in range(n):
    s = subprocess.run(["adb", "shell", f"run-as {pkg} sh -c 'cat files/play-status.txt'"], capture_output=True, text=True).stdout.strip()
    try: vals.append(int(s.split("|")[3]) / 10)
    except Exception: pass
    time.sleep(1)
vals = vals[2:] or vals
print(f"{sum(vals)/len(vals):.1f}" if vals else "0")
PY
}

echo "=== Fast forward: frames per second before and after"
adb shell am force-stop $PKG; sleep 1
adb shell "run-as $PKG sh -c 'rm -f files/play-status.txt files/crash.txt'"
adb shell am start -W -n $PKG/.MainActivity --ez testRemaster false --ez testPlayFirst true >/dev/null
wait_status; sleep 3
shot game-normal
fps_normal=$(avg_fps 10); echo "normal speed: $fps_normal fps"
adb shell input keyevent KEYCODE_BACK; sleep 2
tap_text "fast forward: off" && sleep 1 && tap_text "resume"
sleep 2; fps_ff=$(avg_fps 10); echo "fast forward 2x: $fps_ff fps"
shot fast-forward
python3 -c "import sys; sys.exit(0 if float('$fps_ff') > 1.25*float('$fps_normal') else 1)" \
  && echo "PASS fast forward: $fps_normal fps normal, $fps_ff fps at 2x" \
  || { echo "FAIL fast forward: $fps_normal fps normal, $fps_ff fps at 2x"; fail=1; }

echo "=== Remaster: AI textures, lighting and colour, and the game's speed with it on"
adb shell am force-stop $PKG; sleep 1
adb shell "run-as $PKG sh -c 'rm -rf files/play-status.txt files/crash.txt files/saves/PSP/TEXTURES'"
adb shell am start -W -n $PKG/.MainActivity --ez testRemaster true --ez testPlayFirst true >/dev/null
wait_status; sleep 3
if [ $ok = 1 ]; then echo "PASS Remaster: the game draws with Remaster on ($pics so far)"; else echo "FAIL Remaster: no pictures"; dump; fail=1; fi
fps_rm=$(avg_fps 10); echo "Remaster on: $fps_rm fps (off: $fps_normal fps)"
python3 -c "import sys; sys.exit(0 if float('$fps_rm') >= 0.9*float('$fps_normal') else 1)" \
  && echo "PASS Remaster speed: $fps_rm fps with it on, $fps_normal fps off" \
  || { echo "FAIL Remaster speed: $fps_rm fps with it on, $fps_normal fps off"; fail=1; }
up=0
for i in $(seq 1 90); do
  n=$(adb shell "run-as $PKG sh -c 'ls files/saves/PSP/TEXTURES/*/*.png 2>/dev/null | wc -l'" | tr -d '\r ')
  if [ "${n:-0}" -gt 0 ] 2>/dev/null; then up=1; break; fi
  sleep 1
done
sleep 12
fps_rm2=$(avg_fps 8); echo "Remaster on, after the swap: $fps_rm2 fps"
shot game-remaster
adb shell "run-as $PKG sh -c 'grep -E \"Remaster|remaster|Texture pack|texture\" files/psp-log.txt | head -12'" | tee "$OUT/remaster-lines.txt"
adb shell "run-as $PKG sh -c 'ls -la files/saves/PSP/TEXTURES/*/ | head -8'"
f1=$(adb shell "run-as $PKG sh -c 'ls files/saves/PSP/TEXTURES/*/*.png 2>/dev/null | head -1'" | tr -d '\r')
[ -n "$f1" ] && adb exec-out "run-as $PKG cat $f1" > "$OUT/upscaled-$(basename "$f1")"
grep -q "remaster lighting ready" "$OUT/remaster-lines.txt" && echo "PASS Remaster lighting: built and drawing" || { echo "FAIL Remaster lighting"; fail=1; }
grep -q "AI upscaler cpu\|AI upscaler gpu" "$OUT/remaster-lines.txt" && echo "PASS Remaster AI: the upscaler started" || { echo "FAIL Remaster AI: upscaler didn't start"; fail=1; }
if [ $up = 1 ]; then echo "PASS Remaster AI: upscaled textures saved for the game"; else echo "FAIL Remaster AI: no upscaled textures"; fail=1; fi
grep -q "swapping them in" "$OUT/remaster-lines.txt" && echo "PASS Remaster AI: the game was asked to use them" || { echo "FAIL Remaster AI: no swap"; fail=1; }
dump > "$OUT/log-remaster.txt" 2>&1
adb shell am force-stop $PKG; sleep 1
adb shell am start -W -n $PKG/.MainActivity --ez testRemaster false >/dev/null; sleep 3

echo "=== A game file that isn't there gets a message, and the app stays open"
adb shell "run-as $PKG sh -c 'rm -f files/crash.txt'"
adb shell am start -n $PKG/.MainActivity --es testPath /sdcard/PSP/GAMES/not-here.iso >/dev/null
msg=0
for i in $(seq 1 30); do
  if adb shell "run-as $PKG sh -c 'grep -q \"couldn.t be opened\" files/crash.txt'" 2>/dev/null; then msg=1; break; fi
  sleep 1
done
sleep 3; shot missing-game
adb shell "run-as $PKG sh -c 'head -n 4 files/crash.txt'"
if [ $msg = 1 ]; then echo "PASS missing game: a plain message was shown"; else echo "FAIL missing game: no message"; dump; fail=1; fi
adb shell pidof $PKG >/dev/null && echo "PASS app still open" || { echo "FAIL app closed"; fail=1; }
dump > "$OUT/log.txt" 2>&1
exit $fail
