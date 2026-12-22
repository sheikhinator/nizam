# PSP (working name Orbit)

A rebuilt PSP for Android. The app recreates the PSP's hardware in software (Allegrex CPU, memory, KIRK crypto engine,
display, and later the graphics chip, sound and Media Engine) and boots Sony's real kernel and XMB from the owner's
own official PSP system update file, which the app asks for on first start.

No Sony files are in this repository or the app. Firmware is decrypted on the phone with pspdecrypt (GPLv3,
https://github.com/John-K/pspdecrypt), which is why this project is GPLv3.

- `core/` the PSP machine in C++ (CPU, bus, devices, firmware unpacker, boot loader)
- `app/` the Android app (Kotlin + JNI)
- `tests/` CPU and whole-system tests that run on the build machine
