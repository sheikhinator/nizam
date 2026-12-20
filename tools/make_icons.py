#!/usr/bin/env python3
"""Draws the PSP 2.0 handheld-outline launcher icons. Needs cairosvg. Usage: make_icons.py <out_dir>"""
import os, sys, cairosvg
OUT = sys.argv[1]
RED = "#e8263a"
BG = "#0a0a0f"

def logo(cx, cy, w):
    s = w / 120.0
    return (f'<g transform="translate({cx - 60*s},{cy - 28*s}) scale({s})">'
            f'<rect x="0" y="0" width="120" height="56" rx="28" fill="none" stroke="#fff" stroke-width="5"/>'
            f'<rect x="34" y="12" width="52" height="32" rx="5" fill="{RED}"/>'
            f'<circle cx="17" cy="28" r="6" fill="#fff"/><circle cx="103" cy="28" r="6" fill="#fff"/></g>')

def svg(size, body):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 {size} {size}">{body}</svg>'

def bg(size, round_):
    grad = (f'<defs><radialGradient id="g" cx="0.5" cy="0.35" r="0.75"><stop offset="0" stop-color="#3a0912"/>'
            f'<stop offset="1" stop-color="{BG}"/></radialGradient></defs>')
    shape = (f'<circle cx="{size/2}" cy="{size/2}" r="{size/2}" fill="url(#g)"/>' if round_
             else f'<rect width="{size}" height="{size}" rx="{size*0.22}" fill="url(#g)"/>')
    return grad + shape

DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
for d, k in DENS.items():
    folder = os.path.join(OUT, f"mipmap-{d}")
    os.makedirs(folder, exist_ok=True)
    n = int(48 * k)
    cairosvg.svg2png(bytestring=svg(n, bg(n, False) + logo(n/2, n/2, n*0.66)).encode(), write_to=os.path.join(folder, "ic_launcher.png"))
    cairosvg.svg2png(bytestring=svg(n, bg(n, True) + logo(n/2, n/2, n*0.62)).encode(), write_to=os.path.join(folder, "ic_launcher_round.png"))
    f = int(108 * k)  # Adaptive foreground: 108dp canvas, logo inside the 66dp safe zone.
    cairosvg.svg2png(bytestring=svg(f, logo(f/2, f/2, f*0.52)).encode(), write_to=os.path.join(folder, "ic_launcher_foreground.png"))
os.makedirs(os.path.join(OUT, "values"), exist_ok=True)
with open(os.path.join(OUT, "values", "ic_launcher_background.xml"), "w") as fh:
    fh.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">#1A050B</color>\n</resources>\n')
print("icons written")
