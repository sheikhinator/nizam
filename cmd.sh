shot() { adb exec-out screencap -p > "$1.png" && echo "shot $1"; }
tapt "Message Atlas"
txt "Sam"
key enter
pause 1
shot b1
tapt "Send" ; pause 3
shot b2
ui b2
