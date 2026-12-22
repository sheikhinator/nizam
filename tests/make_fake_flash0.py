#!/usr/bin/env python3
"""Builds a tiny stand-in flash0 for tests: our own test program in place of the
system modules, plus a boot list in the same layout. Contains nothing from Sony."""
import os, struct, sys
elf, out = sys.argv[1], sys.argv[2]
first = sys.argv[3] if len(sys.argv) > 3 else elf   # optional stand-in sysmem
mods = ["/kd/sysmem.prx", "/kd/loadcore.prx"]
names = b""
offs = []
for m in mods:
    offs.append(len(names)); names += m.encode() + b"\0"
mod_start = 0x40
name_start = mod_start + 32 * len(mods)
hdr = bytearray(0x40)
struct.pack_into("<I", hdr, 0, 0x0F803001)
struct.pack_into("<III", hdr, 0x20, mod_start, len(mods), 0)
struct.pack_into("<I", hdr, 0x30, name_start)
table = b"".join(struct.pack("<IIHBB", o, 0, 0x01, 1, 0) + bytes(20) for o in offs)
btcnf = bytes(hdr) + table + names
os.makedirs(f"{out}/kd", exist_ok=True); os.makedirs(f"{out}/vsh/etc", exist_ok=True)
for n in ["pspbtcnf.bin", "pspbtcnf_02g.bin", "pspbtcnf_03g.bin"]:
    open(f"{out}/kd/{n}", "wb").write(btcnf)
open(out + mods[0], "wb").write(open(first, "rb").read())
open(out + mods[1], "wb").write(open(elf, "rb").read())
open(f"{out}/vsh/etc/version.txt", "w").write("release:0.00:\nbuild:test\n")
print("fake flash0 ready at", out)
