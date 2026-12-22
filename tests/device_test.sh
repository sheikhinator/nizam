#!/bin/bash
# Runs on a virtual Android phone (GitHub Actions). Walks through the app the way
# the phone owner would, with stand-in files only. No Sony files are used.
set -u
APK="$1"; FAKE_ELF="$2"; OUT=device-results
PKG=com.sheikh.orbit
mkdir -p "$OUT"
fail=0
step() { echo; echo "=== $*"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png" || true; }
screen_text() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml 2>/dev/null; }
expect() {  # expect <name> <text> [seconds]
  local t=${3:-30}
  for i in $(seq 1 "$t"); do
    if screen_text | grep -q "$2"; then echo "PASS $1: found \"$2\""; shot "$1"; return 0; fi
    sleep 1
  done
  echo "FAIL $1: \"$2\" not on screen"; shot "$1-fail"; screen_text | sed 's/></>\n</g' | grep -o 'text="[^"]*"' | head -40
  echo "--- crash.txt:"; adb shell "run-as $PKG sh -c 'head -c 2000 files/crash.txt'" 2>&1
  echo "--- psp-log.txt:"; adb shell "run-as $PKG sh -c 'tail -n 30 files/psp-log.txt'" 2>&1
  echo "--- files:"; adb shell "run-as $PKG ls -la files" 2>&1
  echo "--- phone log:"; adb logcat -d | grep -E "Orbit|AndroidRuntime|DEBUG|libc|ActivityManager.*orbit" | tail -40
  fail=1; return 1
}
main_alive() { adb shell pidof $PKG >/dev/null; }
put() {  # put <local file> <name in app storage>
  adb push "$1" /data/local/tmp/$2 >/dev/null
  adb shell "cat /data/local/tmp/$2 | run-as $PKG sh -c 'cat > files/$2'"
  adb shell rm /data/local/tmp/$2
}
start_main() { adb shell am start -W -n $PKG/.MainActivity "$@" >/dev/null; }

adb logcat -c
step "Install and open"
adb install -r -g "$APK" || { echo "FAIL install"; exit 1; }
start_main
expect first-start "Set up your PSP" 40

step "A file that isn't a PSP update"
head -c 200000 /dev/urandom > junk.bin; put junk.bin junk.bin
start_main --es testFirmware /data/data/$PKG/files/junk.bin
expect junk-file "isn't a PSP system update"

step "A PS Vita or PS3 style update file"
{ printf 'SCEUF'; head -c 100000 /dev/urandom; } > pup.bin; put pup.bin pup.bin
start_main --es testFirmware /data/data/$PKG/files/pup.bin
expect pup-file "not a PSP one"

step "A 31 MB file shaped like a PSP update, with scrambled contents"
python3 - <<'PY'
import os, struct
psar = b"PSAR" + os.urandom(31_000_000)
hdr = bytearray(0x28); hdr[0:4] = b"\0PBP"; struct.pack_into("<I", hdr, 4, 0x10000)
off = 0x28
for i in range(8): struct.pack_into("<I", hdr, 8 + 4*i, off)
open("fake.pbp", "wb").write(bytes(hdr) + psar)
PY
put fake.pbp fake.pbp
start_main --es testFirmware /data/data/$PKG/files/fake.pbp
if expect fake-pbp "didn't unpack\|unpacker stopped" 180; then
  main_alive && echo "PASS app still open after a bad update file" || { echo "FAIL app closed"; fail=1; }
fi

step "Boot through the real start-up path with a stand-in system (our own test program)"
python3 tests/make_fake_flash0.py "$FAKE_ELF" ff >/dev/null
tar -C ff -cf ff.tar .
adb push ff.tar /data/local/tmp/ff.tar >/dev/null
adb shell "cat /data/local/tmp/ff.tar | run-as $PKG sh -c 'rm -rf files/fw; mkdir -p files/fw/F0; cd files/fw/F0 && tar -xf -'"
adb shell am force-stop $PKG
start_main
sleep 8
shot boot
adb shell pidof $PKG:psp >/dev/null && echo "PASS PSP screen running in its own process" || { echo "FAIL no PSP process"; fail=1; }
python3 - "$OUT/boot.png" <<'PY' || fail=1
import sys, zlib, struct
d = open(sys.argv[1], "rb").read()
# minimal PNG reader for an RGBA/RGB screenshot
w, h, depth, ctype = struct.unpack(">IIBB", d[16:26])
idat = b""; p = 8
while p < len(d):
    n = struct.unpack(">I", d[p:p+4])[0]; t = d[p+4:p+8]
    if t == b"IDAT": idat += d[p+8:p+8+n]
    p += 12 + n
raw = zlib.decompress(idat); bpp = 4 if ctype == 6 else 3; stride = w * bpp
rows = []; prev = bytearray(stride); i = 0
for y in range(h):
    f = raw[i]; line = bytearray(raw[i+1:i+1+stride]); i += 1 + stride
    for x in range(stride):
        a = line[x-bpp] if x >= bpp else 0; b = prev[x]; c = prev[x-bpp] if x >= bpp else 0
        if f == 1: line[x] = (line[x] + a) & 255
        elif f == 2: line[x] = (line[x] + b) & 255
        elif f == 3: line[x] = (line[x] + (a + b) // 2) & 255
        elif f == 4:
            pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2*c)
            line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
    rows.append(line); prev = line
# The test program paints red rising left to right and green rising top to bottom.
pts = [(rows[y][x*bpp], rows[y][x*bpp+1], rows[y][x*bpp+2]) for y in range(0, h, 8) for x in range(0, w, 8)]
lit = sum(1 for r, g, b in pts if r + g > 60)
maxr = max(r for r, g, b in pts if b < 60); maxg = max(g for r, g, b in pts if b < 60)
print(f"lit sample points: {lit} of {len(pts)}, brightest red {maxr}, brightest green {maxg}")
if lit > len(pts) * 0.2 and maxr > 200 and maxg > 200:
    print("PASS the test program drew its picture on the PSP screen")
else:
    print("FAIL the PSP screen didn't show the test picture"); sys.exit(1)
PY

step "A system that can't start: the report must show on screen and be saved to Downloads"
echo broken > broken.prx; put broken.prx broken.prx
adb shell "run-as $PKG cp files/broken.prx files/fw/F0/kd/sysmem.prx"
adb shell "run-as $PKG sh -c 'head -c 20 files/fw/F0/kd/sysmem.prx'"
adb shell rm -f /sdcard/Download/PSP-report-*.txt
adb shell am force-stop $PKG
start_main
if expect failed-start "didn't start" 40; then
  screen_text | grep -q "Most important lines" && echo "PASS the report shows the key lines" || { echo "FAIL no key lines in the report"; fail=1; }
  screen_text | grep -q "not an ELF" && echo "PASS the report names the cause" || { echo "FAIL the cause is missing"; fail=1; }
  screen_text | grep -q "hybrid start" && echo "PASS the report shows the PSP system log" || { echo "FAIL the system log is missing from the report"; fail=1; }
  python3 - "$OUT/failed-start.png" <<'PY' || fail=1
import sys, zlib, struct
d = open(sys.argv[1], "rb").read()
w, h, depth, ctype = struct.unpack(">IIBB", d[16:26])
idat = b""; p = 8
while p < len(d):
    n = struct.unpack(">I", d[p:p+4])[0]; t = d[p+4:p+8]
    if t == b"IDAT": idat += d[p+8:p+8+n]
    p += 12 + n
raw = zlib.decompress(idat); bpp = 4 if ctype == 6 else 3; stride = w * bpp
prev = bytearray(stride); i = 0; white = 0
for y in range(h):
    f = raw[i]; line = bytearray(raw[i+1:i+1+stride]); i += 1 + stride
    for x in range(stride):
        a = line[x-bpp] if x >= bpp else 0; b = prev[x]; c = prev[x-bpp] if x >= bpp else 0
        if f == 1: line[x] = (line[x] + a) & 255
        elif f == 2: line[x] = (line[x] + b) & 255
        elif f == 3: line[x] = (line[x] + (a + b) // 2) & 255
        elif f == 4:
            pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2*c)
            line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
    white += sum(1 for x in range(0, w, 2) if line[x*bpp] > 220 and line[x*bpp+1] > 220 and line[x*bpp+2] > 220)
    prev = line
print(f"white text pixels: {white}")
if white > 3000: print("PASS the report is readable on screen")
else: print("FAIL the report screen looks empty"); sys.exit(1)
PY
  adb shell ls /sdcard/Download/ | grep -q "PSP-report-" && echo "PASS the report was saved in Downloads" || { echo "FAIL no report file in Downloads"; fail=1; }
fi
python3 tests/make_fake_flash0.py "$FAKE_ELF" ff >/dev/null
adb shell "cat /data/local/tmp/ff.tar | run-as $PKG sh -c 'rm -rf files/fw; mkdir -p files/fw/F0; cd files/fw/F0 && tar -xf -'"
adb shell "run-as $PKG rm -f files/crash.txt"

step "The PSP part crashes on purpose: the app must stay and show the report"
start_main --ez testCrash true
sleep 6
start_main
if expect crash-screen "closed unexpectedly" 30; then
  main_alive && echo "PASS app still open after the PSP crashed" || { echo "FAIL app closed"; fail=1; }
  if screen_text | grep -q "Native crash"; then echo "PASS crash report names the cause"; else
    echo "FAIL crash report empty"; fail=1
    screen_text | sed 's/></>\n</g' | grep -o 'text="[^"]*"' | head -40
    echo "--- crash.txt:"; adb shell "run-as $PKG sh -c 'head -c 2000 files/crash.txt'" 2>&1
    echo "--- phone log:"; adb logcat -d | grep -E "Orbit|AndroidRuntime|DEBUG|libc" | tail -30
  fi
fi

step "Tap around for a while"
adb shell monkey -p $PKG --throttle 80 --pct-syskeys 0 --pct-appswitch 0 -s 7 600 > "$OUT/monkey.txt" 2>&1 || true
tail -3 "$OUT/monkey.txt"
grep -q "crashed\|ANR in" "$OUT/monkey.txt" && { echo "FAIL the app crashed or froze under random taps"; fail=1; } || echo "PASS random taps"

adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION.*|Process: $PKG" "$OUT/logcat.txt" | grep -v "testCrash" | grep -q "FATAL EXCEPTION"; then
  echo "FAIL a Java crash shows in the phone log"; grep -A15 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -40; fail=1
fi
echo
[ $fail = 0 ] && echo "ALL DEVICE TESTS PASSED" || echo "SOME DEVICE TESTS FAILED"
exit $fail
