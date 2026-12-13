shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
tapt "What's on my plate today?"
pause 20
shot e1
ui e1
logs 300 e
