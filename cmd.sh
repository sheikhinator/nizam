shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
tap 487 711
pause 4
key back
pause 1
shot d1
ui d1
