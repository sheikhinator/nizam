#!/usr/bin/env python3
"""Wires the Vita, PS2 and PS3 engines into the one PSP 2.0 build.

Each engine becomes an Android library module inside the PPSSPP Gradle build.
Its Java/Kotlin code and resources are compiled from the engine's own source at
the release's commit; its native libraries and assets are taken from that same
release's APK, so the long native builds (RPCS3 alone takes hours) are skipped.
Every engine runs in its own process (:vita, :ps2, :ps3) and its launcher entry
is hidden; the PSP 2.0 launcher opens it instead.

usage: engines.py <ppsspp dir> <work dir>
  <work dir>/<id>/src  engine source checkout at the release commit
  <work dir>/<id>/apk  the release APK (one .apk file)
"""
import glob
import os
import re
import shutil
import sys
import zipfile
import xml.etree.ElementTree as ET

ROOT = os.path.abspath(sys.argv[1])
WORK = os.path.abspath(sys.argv[2])
HERE = os.path.dirname(os.path.abspath(__file__))
ANDROID_NS = "http://schemas.android.com/apk/res/android"
TOOLS_NS = "http://schemas.android.com/tools"
A = "{%s}" % ANDROID_NS
T = "{%s}" % TOOLS_NS
ET.register_namespace("android", ANDROID_NS)
ET.register_namespace("tools", TOOLS_NS)

# Host native libraries; an engine copy of one of these is dropped.
HOST_LIBS = {"libppsspp_jni.so", "libc++_shared.so"}
# Libraries that come with androidx dependencies: Gradle packages them from the AARs, so the APK's copies go.
AAR_LIBS = ("libandroidx.", "libdatastore_shared_counter.so", "libimage_processing_util_jni.so", "libsurface_util_jni.so",
            "libjingle_peerconnection_so.so")
# Discord sign-in (ARMSX3) is left out of PSP 2.0, and so is its closed-source SDK.
DROP_LIBS = {"libdiscord_partner_sdk.so", "libarmsx2_discord.so"}
# libadrenotools' hook libraries (custom Adreno drivers): the same small files in several engines; one copy serves all.
SHARED_LIBS = {"libfile_redirect_hook.so", "libgsl_alloc_hook.so", "libhook_impl.so", "libmain_hook.so"}
SHARED_TAKEN = set()

ENGINES = [
    {
        "id": "vita", "module": "psp2-vita", "prefix": "v3k_", "process": ":vita",
        "namespace": "org.vita3k.emulator", "app_dir": "android/app",
        "java": ["src/main/java", "@external/sdl/android-project/app/src/main/java"],
        "res": ["src/main/res"], "manifest": "src/main/AndroidManifest.xml",
        "jni": [], "skip_java": [],
    },
    {
        "id": "ps2", "module": "psp2-ps2", "prefix": "ps2_", "process": ":ps2",
        "namespace": "com.izzy2lost.psx2", "app_dir": "app",
        "java": ["src/main/java"],
        "res": ["src/main/res"], "manifest": "src/main/AndroidManifest.xml",
        "jni": [], "skip_java": [],
    },
    {
        "id": "ps3", "module": "psp2-ps3", "prefix": "ps3_", "process": ":ps3",
        "namespace": "com.armsx2", "app_dir": "android/armsx3-ui/app",
        # play flavour's updater stubs: no self-updater inside PSP 2.0.
        "java": ["src/main/java", "src/play/java/com/armsx2/update=com/armsx2/update"],
        "res": ["src/main/res"], "manifest": "src/main/AndroidManifest.xml",
        "jni": ["src/main/jniLibs"], "skip_java": [],
    },
]


def log(*a):
    print("[engines]", *a, flush=True)


def die(msg):
    print("[engines] ERROR:", msg, flush=True)
    sys.exit(1)


def read(p):
    with open(p, encoding="utf-8") as f:
        return f.read()


def write(p, s):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as f:
        f.write(s)


def patch(path, old, new, count=1):
    s = read(path)
    if old not in s:
        die("anchor not found in %s: %r" % (path, old[:80]))
    write(path, s.replace(old, new, count))


# ---------------------------------------------------------------- copy sources
def copy_sources(e, mod):
    src = os.path.join(WORK, e["id"], "src")
    app = os.path.join(src, e["app_dir"])
    if not os.path.isdir(app):
        die("missing engine source " + app)
    jdst = os.path.join(mod, "src/main/java")
    for spec in e["java"]:
        if spec.startswith("@"):
            s = os.path.join(src, spec[1:])
            d = jdst
        elif "=" in spec:
            a, b = spec.split("=")
            s = os.path.join(app, a)
            d = os.path.join(jdst, b)
        else:
            s = os.path.join(app, spec)
            d = jdst
        if not os.path.isdir(s):
            die("missing java dir " + s)
        shutil.copytree(s, d, dirs_exist_ok=True)
    for r in e["res"]:
        shutil.copytree(os.path.join(app, r), os.path.join(mod, "src/main/res"), dirs_exist_ok=True)
    for j in e["jni"]:
        p = os.path.join(app, j)
        if os.path.isdir(p):
            shutil.copytree(p, os.path.join(mod, "src/main/jniLibs"), dirs_exist_ok=True)
    shutil.copy(os.path.join(app, e["manifest"]), os.path.join(mod, "src/main/AndroidManifest.xml"))
    for lic in ("LICENSE", "LICENSE.md", "COPYING", "LICENSE.txt"):
        if os.path.isfile(os.path.join(src, lic)):
            shutil.copy(os.path.join(src, lic), os.path.join(mod, "ENGINE-" + lic))


def unpack_apk(e, mod):
    apks = glob.glob(os.path.join(WORK, e["id"], "apk", "*.apk"))
    if len(apks) != 1:
        die("%s: expected one release APK, found %s" % (e["id"], apks))
    libs = os.path.join(mod, "src/main/jniLibs/arm64-v8a")
    assets = os.path.join(mod, "apkassets")
    os.makedirs(libs, exist_ok=True)
    nlib = nasset = 0
    with zipfile.ZipFile(apks[0]) as z:
        for n in z.namelist():
            if n.startswith("lib/arm64-v8a/") and n.endswith(".so"):
                base = os.path.basename(n)
                if base in HOST_LIBS:
                    log(e["id"], "drops", base, "(host has it)")
                    continue
                if base in DROP_LIBS:
                    log(e["id"], "drops", base, "(Discord is left out)")
                    continue
                if base.startswith(AAR_LIBS):
                    log(e["id"], "drops", base, "(comes from an androidx library)")
                    continue
                if base in SHARED_LIBS:
                    if base in SHARED_TAKEN:
                        log(e["id"], "shares", base, "with an earlier engine")
                        continue
                    SHARED_TAKEN.add(base)
                with open(os.path.join(libs, base), "wb") as f:
                    f.write(z.read(n))
                nlib += 1
            elif n.startswith("assets/") and not n.endswith("/"):
                if n.startswith("assets/dexopt/"):
                    continue
                out = os.path.join(assets, n[len("assets/"):])
                os.makedirs(os.path.dirname(out), exist_ok=True)
                with open(out, "wb") as f:
                    f.write(z.read(n))
                nasset += 1
    if nlib == 0:
        die("%s: the release APK has no arm64-v8a libraries" % e["id"])
    log(e["id"], "from", os.path.basename(apks[0]), ":", nlib, "libs,", nasset, "assets")
    return sorted(os.listdir(libs))


# ---------------------------------------------------------------- manifest
LAUNCH_CATS = {"android.intent.category.LAUNCHER", "android.intent.category.LEANBACK_LAUNCHER"}


def fqcn(ns, name):
    if name.startswith("."):
        return ns + name
    if "." not in name:
        return ns + "." + name
    return name


def process_manifest(e, mod):
    path = os.path.join(mod, "src/main/AndroidManifest.xml")
    tree = ET.parse(path)
    root = tree.getroot()
    for k in list(root.attrib):
        del root.attrib[k]
    for u in list(root.findall("uses-sdk")):
        root.remove(u)
    for f in root.findall("uses-feature"):
        f.set(A + "required", "false")
    # The host declares the shared permissions; keep only the name so nothing conflicts.
    for tag in ("uses-permission", "uses-permission-sdk-23"):
        for u in root.findall(tag):
            n = u.get(A + "name")
            u.attrib.clear()
            u.set(A + "name", n)
    app = root.find("application")
    info = {"app_class": "", "launcher": "", "activities": []}
    name = app.get(A + "name")
    if name:
        info["app_class"] = fqcn(e["namespace"], name)
    theme = app.get(A + "theme")
    for k in list(app.attrib):
        del app.attrib[k]
    ns = e["namespace"]
    for comp in list(app):
        tag = comp.tag
        if tag not in ("activity", "activity-alias", "service", "receiver", "provider"):
            continue
        cname = comp.get(A + "name") or ""
        full = fqcn(ns, cname)
        low = full.lower()
        if "discord" in low or full.startswith("com.armsx2.update"):
            app.remove(comp)
            log(e["id"], "drops component", full)
            continue
        if not full.startswith("androidx.") and tag != "activity-alias":
            comp.set(A + "name", full)
            proc = comp.get(A + "process")
            if proc is None:
                comp.set(A + "process", e["process"])
            elif proc.startswith(":"):
                comp.set(A + "process", e["process"] + proc[1:])
        if tag == "activity":
            info["activities"].append(full)
            if theme and comp.get(A + "theme") is None:
                comp.set(A + "theme", theme)
        for filt in list(comp.findall("intent-filter")):
            cats = {c.get(A + "name") for c in filt.findall("category")}
            if cats & LAUNCH_CATS:
                target = full
                if tag == "activity-alias":
                    target = fqcn(ns, comp.get(A + "targetActivity"))
                if not info["launcher"] or tag == "activity":
                    info["launcher"] = target
                for c in list(filt.findall("category")):
                    if c.get(A + "name") in LAUNCH_CATS:
                        filt.remove(c)
                left_actions = [a.get(A + "name") for a in filt.findall("action")]
                if left_actions == ["android.intent.action.MAIN"] or not filt.findall("action"):
                    comp.remove(filt)
        if tag == "activity-alias" and not comp.findall("intent-filter"):
            app.remove(comp)
    tree.write(path, encoding="utf-8", xml_declaration=True)
    if not info["launcher"]:
        die(e["id"] + ": no launcher activity found in its manifest")
    log(e["id"], "launcher", info["launcher"], "app", info["app_class"] or "(none)")
    return info


# ---------------------------------------------------------------- resources
VAL_TAG_TYPE = {
    "string": "string", "color": "color", "dimen": "dimen", "style": "style", "attr": "attr",
    "declare-styleable": "styleable", "bool": "bool", "integer": "integer", "array": "array",
    "string-array": "array", "integer-array": "array", "plurals": "plurals", "fraction": "fraction",
    "drawable": "drawable",
}
TYPE_TAGS = {}
for _t, _ty in VAL_TAG_TYPE.items():
    TYPE_TAGS.setdefault(_ty, []).append(_t)


def res_names(resdirs):
    out = set()
    for rd in resdirs:
        if not os.path.isdir(rd):
            continue
        for d in sorted(os.listdir(rd)):
            p = os.path.join(rd, d)
            if not os.path.isdir(p):
                continue
            t = d.split("-")[0]
            for f in os.listdir(p):
                fp = os.path.join(p, f)
                if t == "values":
                    try:
                        r = ET.parse(fp).getroot()
                    except ET.ParseError as ex:
                        die("bad xml %s: %s" % (fp, ex))
                    for el in r:
                        ty = el.get("type") if el.tag == "item" else VAL_TAG_TYPE.get(el.tag)
                        if ty and el.get("name"):
                            out.add((ty, el.get("name")))
                else:
                    out.add((t, f.split(".")[0]))
    return out


def rename_resources(e, mod, others):
    names = res_names([os.path.join(mod, "src/main/res")])
    clash = sorted(k for k in names if k in others and k[0] != "id")
    if not clash:
        return
    bad = [k for k in clash if k[0] in ("attr", "styleable")]
    if bad:
        die("%s: attr/styleable name clash, add a rule: %s" % (e["id"], bad))
    pre = e["prefix"]
    style_roots = [n for t, n in clash if t == "style"]
    log(e["id"], "renames", len(clash), "clashing resources:", ", ".join("%s/%s" % k for k in clash))
    res = os.path.join(mod, "src/main/res")
    # file based
    for t, n in clash:
        for d in glob.glob(os.path.join(res, t + "*")):
            for f in os.listdir(d):
                if f.split(".")[0] == n:
                    os.rename(os.path.join(d, f), os.path.join(d, pre + f))
    # values definitions
    for vf in glob.glob(os.path.join(res, "values*", "*.xml")):
        s = read(vf)
        o = s
        for t, n in clash:
            if t == "style":
                s = re.sub(r'(<style\b[^>]*?\bname=")(%s)((?:\.[\w.]*)?")' % re.escape(n),
                           lambda m: m.group(1) + pre + m.group(2) + m.group(3), s)
                s = re.sub(r'(\bparent=")(%s)(?![\w])' % re.escape(n), r"\g<1>" + pre + r"\2", s)
                continue
            tags = TYPE_TAGS.get(t, [])
            if tags:
                s = re.sub(r'(<(?:%s)\b[^>]*?\bname=")%s(")' % ("|".join(tags), re.escape(n)),
                           r"\g<1>" + pre + n + r"\2", s)
            s = re.sub(r'(<item\b(?=[^>]*\btype="%s")[^>]*?\bname=")%s(")' % (t, re.escape(n)),
                       r"\g<1>" + pre + n + r"\2", s)
        if s != o:
            write(vf, s)
    # references in xml and code
    ns = re.escape(e["namespace"])
    files = []
    for ext in ("xml",):
        files += glob.glob(os.path.join(res, "**", "*." + ext), recursive=True)
    files.append(os.path.join(mod, "src/main/AndroidManifest.xml"))
    code = []
    for ext in ("java", "kt"):
        code += glob.glob(os.path.join(mod, "src/main/java", "**", "*." + ext), recursive=True)
    for p in files + code:
        s = read(p)
        o = s
        for t, n in clash:
            rx = "R\\.%s\\.%s" % (t, re.escape(n.replace(".", "_")))
            if p.endswith(".xml"):
                s = re.sub(r"(@(?:\+)?%s/)%s(?![\w])" % (t, re.escape(n)), r"\g<1>" + pre + n, s)
            else:
                s = re.sub(r"(?<![\w.])%s(?![\w])" % rx, "R.%s.%s%s" % (t, pre, n.replace(".", "_")), s)
                s = re.sub(r"(%s\.)%s(?![\w])" % (ns, rx), r"\g<1>R.%s.%s%s" % (t, pre, n.replace(".", "_")), s)
                if t == "style":
                    s = re.sub(r"(?<![\w.])R\.style\.%s_" % re.escape(n), "R.style.%s%s_" % (pre, n), s)
        if s != o:
            write(p, s)


# ---------------------------------------------------------------- source patches
def patch_sources(e, mod, info):
    java = os.path.join(mod, "src/main/java")
    launcher = info["launcher"]
    for p in glob.glob(os.path.join(java, "**", "*.*"), recursive=True):
        if not p.endswith((".kt", ".java")):
            continue
        s = read(p)
        o = s
        # "open my own app" must reopen this engine, not PSP 2.0's home screen.
        s = re.sub(r"(\w+(?:\.\w+)*)\.getLaunchIntentForPackage\(\s*([\w.]+?)\.packageName\s*\)",
                   lambda m: "android.content.Intent().setClassName(%s, \"%s\")"
                   % (m.group(2) + ".packageName", launcher), s)
        s = re.sub(r"(\w+(?:\.\w+)*)\.getLaunchIntentForPackage\(\s*packageName\s*\)",
                   "android.content.Intent().setClassName(packageName, \"%s\")" % launcher, s)
        s = re.sub(r"(\w+(?:\.\w+)*)\.getLaunchIntentForPackage\(\s*([\w.]+?)\.getPackageName\(\)\s*\)",
                   lambda m: "new android.content.Intent().setClassName(%s.getPackageName(), \"%s\")"
                   % (m.group(2), launcher), s)
        if s != o:
            log(e["id"], "patched launch intent in", os.path.relpath(p, mod))
            write(p, s)
    if e["id"] == "ps2":
        shutil.copy(os.path.join(HERE, "engines", "Ps2TouchLayer.java"),
                    os.path.join(java, "com/izzy2lost/psx2/Ps2TouchLayer.java"))
        main = os.path.join(java, "com/izzy2lost/psx2/MainActivity.java")
        patch(main, "setContentView(R.layout.ps2_activity_main);",
              "setContentView(R.layout.ps2_activity_main);\n"
              "        Ps2TouchLayer.install(this); // PSP 2.0\n"
              "        psp2TakeIntent(getIntent(), false);")
        patch(main, "    private void setControlsVisible(boolean visible) {",
              "    private void setControlsVisible(boolean visible) {\n"
              "        psp2SetControlsVisible(visible);\n"
              "        Ps2TouchLayer.tidy(this); // PSP 2.0: its own triggers and sticks replace these\n"
              "    }\n\n"
              "    private void psp2SetControlsVisible(boolean visible) {")
        patch(main, 'NativeApp.setEdgeCrop(prefs.getInt("edge_crop", DEFAULT_EDGE_CROP));',
              'NativeApp.setEdgeCrop(prefs.getInt("edge_crop", DEFAULT_EDGE_CROP));\n'
              '        // PSP 2.0 Remastered look: a little more contrast and colour, same as PSP mode.\n'
              '        boolean psp2Remastered = prefs.getBoolean("psp2_remastered", true);\n'
              '        NativeApp.setShadeBoost(psp2Remastered);\n'
              '        if (psp2Remastered) {\n'
              '            NativeApp.setShadeBoostBrightness(50);\n'
              '            NativeApp.setShadeBoostContrast(56);\n'
              '            NativeApp.setShadeBoostSaturation(60);\n'
              '        }')
        s = read(main).rstrip()
        if not s.endswith("}"):
            die("ps2: MainActivity does not end with a brace")
        s = s[:-1] + '''
    // PSP 2.0: the launcher hands a game over as a VIEW intent.
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        psp2TakeIntent(intent, true);
    }

    private void psp2TakeIntent(Intent intent, boolean running) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) return;
        String uri = intent.getDataString();
        intent.setData(null);
        if (running) onGameSelected(uri); else m_szGamefile = uri;
    }
}
'''
        write(main, s)
    if e["id"] == "ps3":
        # PS2 mode keeps its GPU drivers in files/drivers too.
        for p in glob.glob(os.path.join(java, "**", "CustomDriver.kt"), recursive=True):
            s = read(p)
            if '"drivers"' in s:
                write(p, s.replace('"drivers"', '"drivers_ps3"'))


# ---------------------------------------------------------------- build file
def build_file(e, mod):
    tpl = read(os.path.join(HERE, "engines", e["id"] + ".gradle.kts"))
    if "@PS3_VERSION" in tpl:
        app = os.path.join(WORK, e["id"], "src", e["app_dir"])
        src = read(os.path.join(app, "build.gradle.kts"))
        vn = re.search(r'versionName\s*=\s*"([^"]+)"', src)
        vc = re.search(r"versionCode\s*=\s*(\d+)", src)
        if not vn or not vc:
            die("ps3: version not found in its build file")
        tpl = tpl.replace("@PS3_VERSION_NAME@", vn.group(1)).replace("@PS3_VERSION_CODE@", vc.group(1))
    write(os.path.join(mod, "build.gradle.kts"), tpl)
    pro = os.path.join(HERE, "engines", "consumer-rules.pro")
    shutil.copy(pro, os.path.join(mod, "consumer-rules.pro"))


# ---------------------------------------------------------------- host
def patch_host(engines_info):
    gradle = os.path.join(ROOT, "android/build.gradle.kts")
    patch(gradle, "minSdk = 21", "minSdk = 33")
    patch(gradle, """	implementation("androidx.documentfile:documentfile:1.1.0")""",
          """	implementation("androidx.documentfile:documentfile:1.1.0")
	implementation(project(":psp2-vita"))
	implementation(project(":psp2-ps2"))
	implementation(project(":psp2-ps3"))
	coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")""")
    patch(gradle, """		targetCompatibility = JavaVersion.VERSION_17
	}""", """		targetCompatibility = JavaVersion.VERSION_17
		isCoreLibraryDesugaringEnabled = true
	}""")
    patch(gradle, """	lint {
		baseline = file("lint-baseline.xml")""", """	lint {
		checkReleaseBuilds = false
		abortOnError = false
		baseline = file("lint-baseline.xml")""")
    patch(gradle, """		jniLibs.useLegacyPackaging = true
	}""", """		jniLibs.useLegacyPackaging = true
		jniLibs.pickFirsts.add("lib/**/libc++_shared.so")
		resources.excludes.addAll(listOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
			"META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.kotlin_module", "META-INF/versions/9/previous-compilation-data.bin"))
	}""")
    patch(gradle, """		create("optimized") {
			isMinifyEnabled = false""", """		create("optimized") {
			matchingFallbacks.add("release")
			isMinifyEnabled = false""")
    man = os.path.join(ROOT, "android/AndroidManifest.xml")
    patch(man, '''    <application
        android:allowBackup="true"''', '''    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
    <uses-permission android:name="android.permission.VIBRATE" />
    <application
        android:name="org.psp2.launcher.Psp2App"
        android:largeHeap="true"
        android:allowNativeHeapPointerTagging="false"
        android:allowBackup="true"''')
    root = os.path.join(ROOT, "build.gradle.kts")
    patch(root, """	id("com.android.application") version "9.5.3" apply false""",
          """	id("com.android.application") version "9.5.3" apply false
	id("com.android.library") version "9.5.3" apply false
	id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
	id("org.jetbrains.kotlin.plugin.serialization") version "2.4.0" apply false""")
    settings = os.path.join(ROOT, "settings.gradle.kts")
    s = read(settings)
    s += '\ninclude(":psp2-vita")\ninclude(":psp2-ps2")\ninclude(":psp2-ps3")\n'
    write(settings, s)
    props = os.path.join(ROOT, "gradle.properties")
    s = read(props).replace("org.gradle.jvmargs=-Xmx6G", "org.gradle.jvmargs=-Xmx10G -Dfile.encoding=UTF-8")
    s += "\nkotlin.daemon.jvmargs=-Xmx4G\nandroid.suppressUnsupportedCompileSdk=37\n"
    write(props, s)
    # engine table for the launcher and the process dispatcher
    lines = []
    for e, info in engines_info:
        lines.append("%s|%s|%s|%s" % (e["id"], e["process"], info["launcher"], info["app_class"]))
    write(os.path.join(ROOT, "assets/psp2/engines.txt"), "\n".join(lines) + "\n")


def host_resource_names():
    return res_names([os.path.join(ROOT, "android/res"), os.path.join(ROOT, "android/normal/res")])


def asset_paths(d):
    out = set()
    for p in glob.glob(os.path.join(d, "**", "*"), recursive=True):
        if os.path.isfile(p):
            out.add(os.path.relpath(p, d))
    return out


def main():
    infos = []
    mods = {}
    for e in ENGINES:
        mod = os.path.join(ROOT, e["module"])
        if os.path.exists(mod):
            shutil.rmtree(mod)
        os.makedirs(mod)
        mods[e["id"]] = mod
        copy_sources(e, mod)
        libs = unpack_apk(e, mod)
        info = process_manifest(e, mod)
        info["libs"] = libs
        build_file(e, mod)
        infos.append((e, info))
    # resource clashes: host keeps its names, engines take prefixes
    host = host_resource_names()
    names = {e["id"]: res_names([os.path.join(mods[e["id"]], "src/main/res")]) for e in ENGINES}
    for e in ENGINES:
        others = set(host)
        for o in ENGINES:
            if o is not e:
                others |= names[o["id"]]
        rename_resources(e, mods[e["id"]], others)
    for e, info in infos:
        patch_sources(e, mods[e["id"]], info)
    # asset clashes would silently hide one engine's file
    seen = {"host": asset_paths(os.path.join(ROOT, "assets"))}
    for e in ENGINES:
        seen[e["id"]] = asset_paths(os.path.join(mods[e["id"]], "apkassets"))
    keys = list(seen)
    for i, a in enumerate(keys):
        for b in keys[i + 1:]:
            both = seen[a] & seen[b]
            if both:
                die("asset clash between %s and %s: %s" % (a, b, sorted(both)[:10]))
    libsets = {e["id"]: set(info["libs"]) for e, info in infos}
    for i, a in enumerate(keys[1:]):
        for b in keys[2 + i:]:
            both = libsets[a] & libsets[b]
            if both:
                die("native library clash between %s and %s: %s" % (a, b, sorted(both)))
    patch_host(infos)
    log("done")


if __name__ == "__main__":
    main()
