# Nox

Nox is an Android video app (package `app.nox.tv`). It plays streams from Stremio add-ons, keeps a library and watchlist, downloads to an in-app gallery, and uses AI (Groq, OpenRouter or Gemini) for descriptions, recaps and subtitle translation.

## Install

Download `nox/release/Nox-1.0.apk` to an Android phone (Android 8 or newer) and open it.

## Layout

- `nox/src/` Java shell: WebView host, native bridge, downloads, HEVC transcoder
- `nox/assets/www/` the app UI (HTML, CSS, JS, fonts)
- `nox/res/` launcher icons and styles
- `nox/AndroidManifest.xml`
- `nox/build.sh` build script (aapt2, javac, dalvik-exchange, apksigner; no Gradle)

## Build

```
cd nox
bash build.sh            # VC=2 VN=1.1 bash build.sh for a new version
```

The output is `nox/build/Nox.apk`. The signing key `nox.keystore` is not in this repo. Put the original one in `nox/` before building, or an update won't install over 1.0.

## Notes

Torrent sources are shown but not played; Nox plays direct and HLS links only.
