#!/usr/bin/env python3
"""Orbit's small additions to PPSSPP's libretro core (GPL, like the core itself).

- ppsspp_texture_dumping: saves each new game texture as a PNG (memory stick
  PSP/TEXTURES/<game>/new/), so Orbit's Remaster can upscale it on the phone.
- ppsspp_texture_reload: a new value makes the core read the texture folder again,
  so upscaled textures swap in while the game runs.
Usage: patch_core.py <ppsspp source folder>
"""
import sys, pathlib
p = pathlib.Path(sys.argv[1]) / "libretro" / "libretro.cpp"
s = p.read_text()
if "ppsspp_texture_reload" in s:
    print("already patched"); sys.exit(0)
anchor = '   var.key = "ppsspp_enable_wlan";'
assert s.count(anchor) == 1, "anchor not found"
add = '''   // Orbit: save new textures for Remaster, and read the texture folder again on request.
   var.key = "ppsspp_texture_dumping";
   if (environ_cb(RETRO_ENVIRONMENT_GET_VARIABLE, &var) && var.value)
      g_Config.bSaveNewTextures = !strcmp(var.value, "enabled");
   {
      static std::string orbitReloadPrev;
      static bool orbitReplacePrev = false, orbitSavePrev = false;
      std::string reload;
      var.key = "ppsspp_texture_reload";
      if (environ_cb(RETRO_ENVIRONMENT_GET_VARIABLE, &var) && var.value)
         reload = var.value;
      bool changed = reload != orbitReloadPrev || g_Config.bReplaceTextures != orbitReplacePrev
         || g_Config.bSaveNewTextures != orbitSavePrev;
      orbitReloadPrev = reload;
      orbitReplacePrev = g_Config.bReplaceTextures;
      orbitSavePrev = g_Config.bSaveNewTextures;
      if (gpu && changed)
         gpu->NotifyConfigChanged();
   }

'''
s = s.replace(anchor, add + anchor)
p.write_text(s)
print("patched", p)
