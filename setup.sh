set -e
export DEBIAN_FRONTEND=noninteractive
if command -v apt-get >/dev/null; then
  dpkg --configure -a || true
  apt-get update
  # a package this distro really has (snap stubs don't work here, so they don't count)
  has() { v=$(apt-cache policy "$1" 2>/dev/null | sed -n 's/^ *Candidate: //p' | head -n1); [ -n "$v" ] && [ "$v" != "(none)" ] && case "$v" in *snap*) return 1 ;; esac; }
  pick() { L=""; for p in "$@"; do if has "$p"; then L="$L $p"; else echo "(skipping $p: not in this distro)" >&2; fi; done; echo "$L"; }
  first() { for p in "$@"; do if has "$p"; then echo "$p"; return 0; fi; done; echo ""; }
  case "xfce" in
    xfce) P="xfce4 xfce4-terminal xfce4-goodies" ;;
    lxqt) P="lxqt-core lxqt-config qterminal openbox" ;;
    mate) P="mate-desktop-environment-core mate-terminal" ;;
    kde)  P="kde-plasma-desktop konsole" ;;
  esac
  D=$(pick $P)
  [ -n "$D" ] || { echo "This distro has no xfce desktop packages. Try XFCE or another distro."; exit 3; }
  apt-get install -y -f || true
  nice -n 10 apt-get install -y --no-install-recommends $D $(pick dbus-x11 tigervnc-standalone-server tigervnc-tools xdotool x11-utils fonts-dejavu-core ca-certificates sudo nano curl wget git python3 xdg-utils)
  echo "Desktop installed. Adding a web browser..."
  B=$(first firefox-esr firefox)
  if [ -z "$B" ] && grep -qi '^ID=ubuntu' /etc/os-release 2>/dev/null; then
    # Ubuntu's own Firefox is a snap, which can't run here: use Mozilla's real Firefox package
    mkdir -p /etc/apt/keyrings /etc/apt/preferences.d
    if curl -fsSL https://packages.mozilla.org/apt/repo-signing-key.gpg -o /etc/apt/keyrings/packages.mozilla.org.asc; then
      echo "deb [signed-by=/etc/apt/keyrings/packages.mozilla.org.asc] https://packages.mozilla.org/apt mozilla main" > /etc/apt/sources.list.d/mozilla.list
      printf 'Package: *\nPin: origin packages.mozilla.org\nPin-Priority: 1000\n' > /etc/apt/preferences.d/mozilla
      apt-get update || true
      B=$(first firefox)
    fi
  fi
  [ -n "$B" ] || B=$(first falkon epiphany-browser netsurf-gtk)
  if [ -n "$B" ]; then nice -n 10 apt-get install -y --no-install-recommends $B fonts-noto-color-emoji 2>/dev/null || nice -n 10 apt-get install -y --no-install-recommends $B || echo "The browser ($B) didn't install. The desktop still works."
  else echo "No browser package found for this distro. The desktop still works."; fi
elif command -v dnf >/dev/null; then
  case "xfce" in xfce) G="xfce-desktop" ;; lxqt) G="lxqt-desktop" ;; mate) G="mate-desktop" ;; kde) G="kde-desktop" ;; esac
  dnf -y install epel-release 2>/dev/null || true
  dnf -y group install $G --setopt=install_weak_deps=False || dnf -y groupinstall $G
  dnf -y install tigervnc-server-minimal dbus-x11 xdotool dejavu-sans-fonts git python3 nano curl
  dnf -y install firefox || echo "The browser didn't install. The desktop still works."
elif command -v pacman >/dev/null; then
  pacman-key --init >/dev/null 2>&1 || true; pacman-key --populate >/dev/null 2>&1 || true
  case "xfce" in xfce) P="xfce4 xfce4-goodies" ;; lxqt) P="lxqt openbox" ;; mate) P="mate mate-terminal" ;; kde) P="plasma-desktop konsole" ;; esac
  nice -n 10 pacman -Syu --noconfirm --needed $P tigervnc xdotool ttf-dejavu git python nano curl
  pacman -S --noconfirm --needed firefox || echo "The browser didn't install. The desktop still works."
elif command -v zypper >/dev/null; then
  case "xfce" in xfce) T=xfce ;; lxqt) T=lxqt ;; mate) T=mate ;; kde) T=kde_plasma ;; esac
  zypper -n refresh
  zypper -n install -t pattern $T || true
  zypper -n install tigervnc xorg-x11-Xvnc xdotool dejavu-fonts dbus-1-x11 git python3 nano curl
  zypper -n install MozillaFirefox || echo "The browser didn't install. The desktop still works."
elif command -v apk >/dev/null; then
  sed -i 's/^#\(.*community\)/\1/' /etc/apk/repositories || true
  apk update
  case "xfce" in xfce) P="xfce4 xfce4-terminal" ;; lxqt) P="lxqt-desktop openbox" ;; mate) P="mate-desktop-environment" ;; kde) P="plasma-desktop konsole" ;; esac
  apk add $P tigervnc xkbcomp xkeyboard-config font-misc-misc font-cursor-misc dbus dbus-x11 xdotool font-dejavu git python3 nano curl bash
  apk add firefox || echo "The browser didn't install. The desktop still works."
else
  echo "Unknown package manager"; exit 1
fi
# one name for "the browser", whichever one this distro got (sandbox off: it can't work inside Atlas)
mkdir -p /usr/local/bin /root/Desktop
cat > /usr/local/bin/atlas-browser <<'EOF'
#!/bin/sh
export MOZ_FAKE_NO_SANDBOX=1 MOZ_DISABLE_CONTENT_SANDBOX=1 QTWEBENGINE_DISABLE_SANDBOX=1 QTWEBENGINE_CHROMIUM_FLAGS=--no-sandbox
for b in firefox-esr firefox falkon epiphany netsurf-gtk netsurf; do command -v "$b" >/dev/null 2>&1 && exec "$b" "$@"; done
echo "No web browser on this PC yet" >&2; exit 1
EOF
chmod +x /usr/local/bin/atlas-browser
printf '[Desktop Entry]\nType=Application\nName=Web browser\nExec=atlas-browser %%u\nIcon=web-browser\nTerminal=false\n' > /root/Desktop/web-browser.desktop
chmod +x /root/Desktop/web-browser.desktop
mkdir -p /root/.config/xfce4 && printf 'WebBrowser=custom-WebBrowser\n' > /root/.config/xfce4/helpers.rc
mkdir -p /root/.local/share/xfce4/helpers && printf '[Desktop Entry]\nNoDisplay=true\nVersion=1.0\nEncoding=UTF-8\nType=X-XFCE-Helper\nX-XFCE-Category=WebBrowser\nX-XFCE-CommandsWithParameter=atlas-browser "%%s"\nIcon=web-browser\nName=Atlas browser\nX-XFCE-Commands=atlas-browser\n' > /root/.local/share/xfce4/helpers/custom-WebBrowser.desktop
echo "Atlas PC is ready"
