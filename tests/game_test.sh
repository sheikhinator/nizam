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

echo "=== Open the game panel with back, then quit to the menu"
adb shell input keyevent KEYCODE_BACK; sleep 2; shot panel
adb shell "run-as $PKG sh -c 'cat files/play-status.txt'"
dump > "$OUT/log.txt" 2>&1
exit $fail
