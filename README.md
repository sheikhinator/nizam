# PSP 2.0

A personal Android app that turns an Infinix GT 50 Pro into a PSP, with PS Vita, PS2 and PS3 (test) modes in the same app.

**Stage one (this branch):** PSP mode with the "PSP era reborn" home screen, the real PSP system menu
(XMB) from your own firmware update file, ISO/CSO/CHD/EBOOT/homebrew/ZIP support, 4K rendering with
automatic step-down to hold full speed, a "Remastered" look (NNEDI3 neural texture upscaling, bloom,
colour, AMD FSR sharpening), clean fading touch controls, online ad hoc play with server relay, and
Groq / Gemini / OpenRouter keys with automatic fastest-provider switching.

## How it's built

There is no engine code in this branch. The GitHub Actions workflow downloads PPSSPP at the commit in
`PPSSPP_COMMIT`, applies `overlay/apply.py` (our launcher, icons, theme and small patches), and builds a
signed arm64 APK. Each build is published as a release named `psp2-build-N`.

- `overlay/java/org/psp2/launcher/` – the home screen, game scanner, AI key store and provider router
- `overlay/apply.py` – every change made to PPSSPP, each one checked so an engine update can't skip it
- `overlay/theme.ini` – the engine's menu colours
- `tools/make_icons.py` – draws the launcher icons

`psp2.keystore` signs the APK so each build installs over the last one. It is for this personal app only.

## Licences

PSP 2.0 is built on [PPSSPP](https://www.ppsspp.org/) by Henrik Rydgård and the PPSSPP team, licensed
under the GNU GPL v2 or later (see `LICENSE`). PSP 2.0's own code is under the same licence.
Vita mode is [Vita3K](https://github.com/Vita3K/Vita3K) (GNU GPL v2), PS2 mode is
[PSX2](https://github.com/izzy2lost/PSX2) by izzy2lost, based on PCSX2 (GNU GPL v3), and PS3 test mode is
[ARMSX3](https://github.com/ARMSX2/ARMSX3), based on RPCS3 (GNU GPL v2). `overlay/fetch_engines.sh` takes each
engine's official release and the matching source, and `overlay/engines.py` builds them into the app as
separate modules, each running in its own process. The exact versions are listed on each release.
Orbitron font: SIL Open Font License 1.1 (`overlay/assets/psp2/Orbitron-OFL.txt`).

No Sony firmware, BIOS, games or artwork are included. Use your own firmware update file and your own games.
