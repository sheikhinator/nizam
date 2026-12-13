shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
key back
tap 241 1121
txt "Sam"
pause 1
shot c1
ui c1
