shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
shot a2
ui a2
