#!/usr/bin/env bash
# Fetches the three extra engines for PSP 2.0 into $1 (work dir):
#   <work>/<id>/apk/<official release APK>  (native code and assets come from here)
#   <work>/<id>/src                          (the same version's source: Java/Kotlin/resources are built from it)
# Needs GH_TOKEN for `gh`. Writes <work>/versions.txt for the release notes.
set -euo pipefail
WORK=$(realpath -m "$1"); mkdir -p "$WORK"
VERS="$WORK/versions.txt"; : > "$VERS"

clone_at() {  # repo commit-or-tag dir
  git init -q "$3"
  git -C "$3" remote add origin "https://github.com/$1.git"
  git -C "$3" fetch -q --depth 1 origin "$2"
  git -C "$3" checkout -q FETCH_HEAD
  echo "[fetch] $1 at $(git -C "$3" rev-parse HEAD)"
}

assets() { gh release view "$2" --repo "$1" --json assets --jq '.assets[].name' 2>/dev/null || true; }

# ---------------------------------------------------------------- Vita mode: Vita3K (GPL v2)
mkdir -p "$WORK/vita/apk"
VITA_SHA=""
echo "[fetch] Vita3K continuous assets:"; assets Vita3K/Vita3K continuous | sed 's/^/  /'
A=$(assets Vita3K/Vita3K continuous | grep -i 'android.*\.apk$\|\.apk$' | head -1 || true)
if [ -n "$A" ]; then
  gh release download continuous --repo Vita3K/Vita3K -p "$A" -D "$WORK/vita/apk"
  VITA_SHA=$(git ls-remote https://github.com/Vita3K/Vita3K refs/tags/continuous | cut -f1)
else
  TAG=$(gh release view --repo Vita3K/Vita3K-builds --json tagName --jq .tagName)
  echo "[fetch] Vita3K-builds $TAG assets:"; assets Vita3K/Vita3K-builds "$TAG" | sed 's/^/  /'
  A=$(assets Vita3K/Vita3K-builds "$TAG" | grep -i 'android.*\.apk$' | head -1 || true)
  [ -n "$A" ] || { echo "::error::No Vita3K Android APK found"; exit 1; }
  gh release download "$TAG" --repo Vita3K/Vita3K-builds -p "$A" -D "$WORK/vita/apk"
  SHORT=$(echo "$A" | grep -oE '[0-9a-f]{7,40}' | tail -1 || true)
  VITA_SHA=$(gh api "repos/Vita3K/Vita3K/commits/$SHORT" --jq .sha)
fi
echo "[fetch] Vita APK: $(ls "$WORK/vita/apk")"
clone_at Vita3K/Vita3K "$VITA_SHA" "$WORK/vita/src"
git -C "$WORK/vita/src" submodule update -q --init --depth 1 external/sdl
echo "Vita mode: Vita3K $(ls "$WORK/vita/apk"), source https://github.com/Vita3K/Vita3K/tree/$VITA_SHA" >> "$VERS"

# ---------------------------------------------------------------- PS2 mode: PSX2 by izzy2lost, PCSX2-based (GPL v3)
PS2_TAG=1.3.2
mkdir -p "$WORK/ps2/apk"
echo "[fetch] PSX2 $PS2_TAG assets:"; assets izzy2lost/PSX2 "$PS2_TAG" | sed 's/^/  /'
A=$(assets izzy2lost/PSX2 "$PS2_TAG" | grep -i '\.apk$' | grep -iv 'debug' | head -1 || true)
[ -n "$A" ] || { echo "::error::PSX2 $PS2_TAG has no APK"; exit 1; }
gh release download "$PS2_TAG" --repo izzy2lost/PSX2 -p "$A" -D "$WORK/ps2/apk"
clone_at izzy2lost/PSX2 "refs/tags/$PS2_TAG" "$WORK/ps2/src"
echo "PS2 mode: PSX2 $PS2_TAG ($A), source https://github.com/izzy2lost/PSX2/tree/$PS2_TAG" >> "$VERS"

# ---------------------------------------------------------------- PS3 test mode: ARMSX3, RPCS3-based (GPL v2)
PS3_TAG=1.9.5
mkdir -p "$WORK/ps3/apk"
echo "[fetch] ARMSX3 $PS3_TAG assets:"; assets ARMSX2/ARMSX3 "$PS3_TAG" | sed 's/^/  /'
ALL=$(assets ARMSX2/ARMSX3 "$PS3_TAG" | grep -i '\.apk$' | grep -iv 'debug' || true)
# The GT 50 Pro's Dimensity CPU has the dot-product instructions, so prefer the build that uses them.
A=$(echo "$ALL" | grep -i 'a13' | head -1 || true)
[ -n "$A" ] || A=$(echo "$ALL" | head -1)
[ -n "$A" ] || { echo "::error::ARMSX3 $PS3_TAG has no APK"; exit 1; }
gh release download "$PS3_TAG" --repo ARMSX2/ARMSX3 -p "$A" -D "$WORK/ps3/apk"
clone_at ARMSX2/ARMSX3 "refs/tags/$PS3_TAG" "$WORK/ps3/src"
DOT=false; echo "$A" | grep -qiE 'a1[135]' && DOT=true
echo "$DOT" > "$WORK/ps3/needs_dotprod"
echo "PS3 test mode: ARMSX3 $PS3_TAG ($A), source https://github.com/ARMSX2/ARMSX3/tree/$PS3_TAG" >> "$VERS"

cat "$VERS"
