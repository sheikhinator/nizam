shot() { adb exec-out screencap -p > "/tmp/$1.png" && ffmpeg -loglevel error -y -i "/tmp/$1.png" -vf scale=540:-1 -q:v 5 "$1.jpg" && echo "shot $1"; }
ash service call alarm 3 s16 Asia/Karachi >/dev/null; ash settings put global auto_time_zone 0; ash cmd alarm set-timezone Asia/Karachi 2>/dev/null; ash date
shot a1
tapt "What should I call you?"
pause 2
shot a2
ui a2
