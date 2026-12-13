#!/bin/bash
# Waits for steps on cloud-phone/cmd, runs them on the phone, and pushes what it saw to cloud-phone/out.
set -u
W=$GITHUB_WORKSPACE
URL="https://x-access-token:${GH_TOKEN}@github.com/${REPO}.git"
git config --global user.name "atlas-cloud-phone"; git config --global user.email "cloud-phone@users.noreply.github.com"
adb wait-for-device
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb install -r "$W/Atlas.apk" && echo "installed $(cat $W/atlas_tag.txt)"
OUT=$W/out; last=""; idle=$(date +%s)
push_out() {
  rm -rf /tmp/o && mkdir -p /tmp/o && cp -a "$OUT/." /tmp/o/ && cd /tmp/o && git init -q && git checkout -q -b out && git add -A && git commit -qm "out $1" && git push -q -f "$URL" out:refs/heads/cloud-phone/out; cd "$W"
}
mkdir -p "$OUT"; echo "ready $(cat $W/atlas_tag.txt)" > "$OUT/log.txt"; echo 0 > "$OUT/seq"; push_out ready
while true; do
  h=$(git ls-remote "$URL" refs/heads/cloud-phone/cmd 2>/dev/null | cut -f1)
  if [ -n "$h" ] && [ "$h" != "$last" ]; then
    last=$h
    rm -rf /tmp/c && git clone -q --depth 1 -b cloud-phone/cmd "$URL" /tmp/c
    seq=$(cat /tmp/c/seq 2>/dev/null || echo x)
    rm -rf "$OUT"; mkdir -p "$OUT"
    ( cd "$OUT" && source "$W/.github/cloud/helpers.sh" && timeout 900 bash -c "source $W/.github/cloud/helpers.sh; cd $OUT; source /tmp/c/cmd.sh" ) > "$OUT/log.txt" 2>&1
    echo "$seq" > "$OUT/seq"
    grep -q '^QUIT$' /tmp/c/cmd.sh && { push_out "$seq"; exit 0; }
    push_out "$seq"; idle=$(date +%s)
  fi
  [ $(( $(date +%s) - idle )) -gt 3000 ] && { echo "idle, stopping"; exit 0; }
  sleep 2
done
