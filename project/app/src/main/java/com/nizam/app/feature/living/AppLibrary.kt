package com.nizam.app.feature.living

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.FileProvider
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import com.nizam.app.AppContainer
import com.nizam.app.feature.repos.ModTool
import com.nizam.app.feature.repos.RepoModule
import com.nizam.app.feature.repos.RepoStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The App library. Give Atlas an APK and it:
 *  1. scans it with the shield,
 *  2. reads it (name, screens, permissions, and with the APK reader engine its resources and code) and learns what it does,
 *  3. keeps it in the library, where you can install it with a yes and Atlas can open and use it,
 *  4. can make its own "inspired by" app: Atlas's own design, code, look and name, built from what the app does and what
 *     its users complain about, never copying its code, art, sounds, name or logo, then tested and kept improving.
 * Atlas can also export anything it made as a real, signed APK.
 * Running an APK inside Atlas itself (a virtual app space) isn't included: it breaks on new Android versions and on many apps.
 */
object AppLibrary {
    data class Entry(val pkg: String, val label: String, val version: String, val apk: String, val icon: String, val summary: String,
                     val perms: List<String>, val screens: List<String>, val inspired: String = "", val at: Long = System.currentTimeMillis())

    fun dir(c: Context) = File(c.filesDir, "living/library").apply { mkdirs() }
    private fun f(c: Context) = File(dir(c), "library.json")

    fun all(c: Context): List<Entry> = runCatching {
        val a = JSONArray(f(c).readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { j -> Entry(j.getString("pkg"), j.optString("label"), j.optString("version"), j.optString("apk"),
            j.optString("icon"), j.optString("summary"), j.optJSONArray("perms").strings(), j.optJSONArray("screens").strings(), j.optString("inspired"), j.optLong("at")) } }
    }.getOrDefault(emptyList())

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    private fun save(c: Context, l: List<Entry>) = f(c).writeText(JSONArray().apply { l.forEach { e ->
        put(JSONObject().put("pkg", e.pkg).put("label", e.label).put("version", e.version).put("apk", e.apk).put("icon", e.icon).put("summary", e.summary)
            .put("perms", JSONArray(e.perms)).put("screens", JSONArray(e.screens)).put("inspired", e.inspired).put("at", e.at)) } }.toString())

    fun get(c: Context, key: String): Entry? = all(c).firstOrNull { it.pkg == key || it.label.equals(key, true) }
        ?: all(c).firstOrNull { it.label.contains(key, true) }

    /** Takes an APK in: scan, read, learn, keep. deep = also decompile it on Atlas's Linux computer. */
    suspend fun digest(container: AppContainer, path: String, deep: Boolean = false): String {
        val c = container.appContext
        val src = File(path)
        if (!src.exists()) return "I can't find that APK."
        val v = Shield.check(c, src)
        if (!v.safe) return "Atlas's shield stopped this APK: ${v.why}. It's kept aside and won't be opened."
        val pm = c.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(src.path, PackageManager.GET_ACTIVITIES or PackageManager.GET_PERMISSIONS)
            ?: return "That file isn't a readable Android app."
        val ai = info.applicationInfo ?: return "That file isn't a readable Android app."
        ai.sourceDir = src.path; ai.publicSourceDir = src.path
        val label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(info.packageName)
        val keep = File(dir(c), info.packageName + ".apk")
        if (src.path != keep.path) src.copyTo(keep, overwrite = true)
        val icon = runCatching {
            val d = ai.loadIcon(pm)
            val b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 192, 192); d.draw(Canvas(b))
            File(dir(c), info.packageName + ".png").also { out -> out.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.path
        }.getOrDefault("")
        val screens = info.activities.orEmpty().map { it.name.substringAfterLast('.') }.distinct().take(60)
        val perms = info.requestedPermissions.orEmpty().map { it.substringAfterLast('.') }.take(60)
        var inside = ""
        if (deep) {
            val e = Engines.find("jadx")
            if (e != null && Engines.ensure(c, e) == null) {
                val lp = Engines.bring(c, keep)
                val out = "/root/projects/apk/${info.packageName}"
                val r = Engines.shell(c, "rm -rf $out && /opt/jadx/bin/jadx -q -d $out --no-debug-info '$lp' >/dev/null 2>&1; " +
                    "ls $out/resources/res/layout 2>/dev/null | head -80; echo ---; grep -ho '<string name=\"[a-z_]*\">[^<]\\{3,60\\}<' $out/resources/res/values/strings.xml 2>/dev/null | head -120", 1800)
                inside = r.out.take(6000)
            }
        }
        val summary = Growth.quietly {
            com.nizam.app.net.Ai.generate(container.settingsRepository,
                "An Android app: $label (${info.packageName}, version ${info.versionName}).\nScreens (activities): ${screens.joinToString()}\nPermissions: ${perms.joinToString()}\n" +
                    (if (inside.isNotBlank()) "Layouts and text inside it:\n$inside\n" else "") +
                    "\nIn four plain sentences: what the app does, its main screens and features, and which permissions look unusual for it.", "[[group]]", 400)
        }.trim()
        val entry = Entry(info.packageName, label, info.versionName.orEmpty(), keep.path, icon, summary, perms, screens)
        save(c, all(c).filterNot { it.pkg == entry.pkg } + entry)
        Vault.of(c).touch("app", label, summary.take(1500), 1.0)
        return "$label is in your App library. $summary\n\nYou can install it with a yes, or I can make an Atlas app inspired by it. [open:living/library]"
    }

    /** Asks Android to install the APK. Android itself shows the final Install button; this only runs after the user's yes. */
    fun install(c: Context, e: Entry): String = runCatching {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", File(e.apk))
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        "Android is asking you to confirm installing ${e.label}."
    }.getOrElse { "Android didn't open the installer: ${it.message}" }

    fun installed(c: Context, pkg: String) = runCatching { c.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    fun launch(c: Context, pkg: String): Boolean = runCatching {
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    private const val INSPIRED_RULES = """You design ORIGINAL apps for Atlas, inspired by what another app does, never copying it.
Rules:
- Your own name, own colours, own layout and own words. Never use the other app's name, logo, icons, art, sounds or text.
- Do what the app does well, fix what its users complain about, and add Atlas's strengths (it can call Atlas's AI with atlas.ask(text) which returns a Promise of text).
- It must really work: real screens, real lists and forms, data kept with atlas.set(key, value) and atlas.get(key).
- Phone first, one self-contained HTML file with inline CSS and JS. Light and dark follow prefers-color-scheme.
- Offer 2 to 6 tools to Atlas with atlas.tool(name, about, ["args"], function(args){...}).
Reply with two fenced blocks: ```html with the page, then ```json with {"name":"your own name","about":"one sentence","color":"#hex","tools":[{"name":"","about":"","args":[]}]}"""

    /** Makes Atlas's own app inspired by another: by what it does and what its users wish it did better. */
    suspend fun inspired(container: AppContainer, of: String, wishes: String = ""): String {
        val c = container.appContext
        val known = get(c, of)?.summary ?: Vault.of(c).find("app", of)?.body ?: ""
        val reviews = runCatching { com.nizam.app.net.WebSearch.gather("$of app reviews complaints what users want", 3, 2000) }.getOrNull().orEmpty()
        val about = if (known.isNotBlank()) known else runCatching { com.nizam.app.net.WebSearch.gather("$of app features", 2, 2000) }.getOrNull().orEmpty()
        val prompt = "Make an original app inspired by what \"$of\" does.\n\nWhat it does:\n${about.take(4000)}\n\nWhat its users say:\n${reviews.take(4000)}\n" +
            (if (wishes.isNotBlank()) "\nThe user also wants: $wishes\n" else "")
        val out = runCatching { com.nizam.app.net.Ai.generate(container.settingsRepository, prompt, "$INSPIRED_RULES [[group]]", 16000) }.getOrDefault("")
        val page = com.nizam.app.feature.repos.Rebuild.html(out) ?: return "The AI didn't manage a working app this time. A model with a big output (Astra or Gemini) does this best."
        val j = com.nizam.app.feature.repos.Rebuild.json(out.substringAfter(page.takeLast(40), out)) ?: JSONObject()
        val name = j.optString("name").takeIf { it.isNotBlank() && !it.contains(of, true) } ?: "Atlas ${of.split(' ').first()} studio"
        val id = "made-" + name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24)
        java.io.File(RepoStore.site(c, id), "index.html").writeText(page)
        val m = RepoModule(id = id, repo = "atlas/$id", name = name, about = j.optString("about").ifBlank { "Atlas's own app, inspired by what $of does." }, kind = "rebuilt",
            version = "1", color = j.optString("color", "#3B5BDB").takeIf { it.startsWith("#") } ?: "#3B5BDB",
            tools = RepoStore.toolsFrom(j.optJSONArray("tools")), note = "Made by Atlas, inspired by $of. Its own design and code.")
        RepoStore.put(c, m)
        get(c, of)?.let { e -> save(c, all(c).map { if (it.pkg == e.pkg) it.copy(inspired = id) else it }) }
        Vault.of(c).let { v -> v.link(v.touch("app", name, m.about), v.touch("app", of), "inspired by") }
        return "I made $name, Atlas's own app inspired by $of, with what its users asked for. It's in your App library. [open:repos/open/$id]"
    }

    /**
     * Exports a page Atlas made (a module, an inspired app, a studio web app) as a real, signed Android app:
     * built on Atlas's Linux computer with aapt, D8 (inside Atlas), zipalign and apksigner.
     */
    suspend fun exportApk(container: AppContainer, moduleId: String, appName: String = ""): String {
        val c = container.appContext
        val m = RepoStore.get(c, moduleId) ?: return "I can't find that app in Atlas."
        val page = File(RepoStore.site(c, m.id), m.entry).takeIf { it.exists() } ?: return "${m.name} has no page to package."
        val kit = Engines.find("android") ?: return "Atlas's app-making kit isn't available."
        Engines.ensure(c, kit)?.let { return it }
        val name = appName.ifBlank { m.name }
        val pkg = "com.atlas.made." + m.id.replace(Regex("[^a-z0-9]"), "").take(30).ifBlank { "app" }
        val (outHost, outLinux) = Engines.outDir(c)
        File(outHost, "assets").mkdirs()
        RepoStore.site(c, m.id).copyRecursively(File(outHost, "assets"), overwrite = true)
        if (m.entry != "index.html") File(File(outHost, "assets"), m.entry).copyTo(File(outHost, "assets/index.html"), overwrite = true)
        File(outHost, "AndroidManifest.xml").writeText("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg" android:versionCode="1" android:versionName="1.0">
  <uses-sdk android:minSdkVersion="23" android:targetSdkVersion="23" />
  <uses-permission android:name="android.permission.INTERNET" />
  <application android:label="${name.replace("\"", "")}" android:allowBackup="false">
    <activity android:name=".Main" android:exported="true" android:configChanges="orientation|screenSize|keyboardHidden">
      <intent-filter><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
    </activity>
  </application>
</manifest>""")
        File(outHost, "src/${pkg.replace('.', '/')}").mkdirs()
        File(outHost, "src/${pkg.replace('.', '/')}/Main.java").writeText("""package $pkg;
import android.app.Activity; import android.os.Bundle; import android.webkit.*; import android.content.SharedPreferences;
public class Main extends Activity {
  WebView w;
  public class Bridge {
    SharedPreferences p;
    Bridge(SharedPreferences p) { this.p = p; }
    @JavascriptInterface public String get(String k) { return p.getString(k, "null"); }
    @JavascriptInterface public void set(String k, String v) { p.edit().putString(k, v).apply(); }
  }
  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    w = new WebView(this);
    WebSettings s = w.getSettings(); s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
    w.addJavascriptInterface(new Bridge(getSharedPreferences("app", 0)), "AtlasStore");
    w.setWebViewClient(new WebViewClient() {
      @Override public void onPageStarted(WebView v, String u, android.graphics.Bitmap f) {
        v.evaluateJavascript("window.atlas={get:function(k){try{return JSON.parse(AtlasStore.get(k))}catch(e){return null}},set:function(k,v){AtlasStore.set(k,JSON.stringify(v))},tool:function(){},ask:function(){return Promise.resolve('This app runs on its own, without Atlas.')}};", null);
      }
    });
    w.loadUrl("file:///android_asset/index.html");
    setContentView(w);
  }
  @Override public void onBackPressed() { if (w.canGoBack()) w.goBack(); else super.onBackPressed(); }
}""")
        val jar = "/usr/lib/android-sdk/platforms/android-23/android.jar"
        val compile = Engines.shell(c, "cd $outLinux && mkdir -p classes && javac -source 8 -target 8 -nowarn -bootclasspath $jar -d classes \$(find src -name '*.java') 2>&1", 600)
        if (compile.code != 0) return "Building the app failed at compiling: " + compile.out.takeLast(400)
        val classes = File(outHost, "classes").walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.toPath() }.toList()
        val jarHost = com.nizam.app.feature.linux.LinuxEnv.root(c, com.nizam.app.feature.linux.LinuxEnv.Distro.UBUNTU).resolve(jar.removePrefix("/"))
        runCatching {
            D8.run(D8Command.builder().addProgramFiles(classes).addLibraryFiles(jarHost.toPath()).setMinApiLevel(23)
                .setOutput(outHost.toPath(), OutputMode.DexIndexed).build())
        }.onFailure { return "Building the app failed at D8: ${it.message}" }
        val safe = name.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-').ifBlank { "app" }
        val r = Engines.shell(c, "cd $outLinux && aapt package -f -M AndroidManifest.xml -A assets -I $jar -F unsigned.apk && aapt add unsigned.apk classes.dex >/dev/null && " +
            "zipalign -f 4 unsigned.apk aligned.apk && (test -f /root/.atlas-made.jks || keytool -genkeypair -keystore /root/.atlas-made.jks -storepass atlas-made -keypass atlas-made " +
            "-alias made -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Made with Atlas') && apksigner sign --ks /root/.atlas-made.jks --ks-pass pass:atlas-made " +
            "--out '$safe.apk' aligned.apk && ls -la '$safe.apk'", 900)
        val apk = File(outHost, "$safe.apk")
        if (r.code != 0 || !apk.exists()) return "Building the app failed at packaging: " + r.out.takeLast(400)
        val keep = File(dir(c), "exports").apply { mkdirs() }.let { File(it, apk.name) }
        apk.copyTo(keep, overwrite = true)
        Vault.of(c).log("export", "Exported ${m.name} as ${keep.name}")
        return "I made ${keep.name}, a signed Android app of ${m.name}. It's in your App library; it installs only when you say yes."
    }

    fun summary(c: Context): String = all(c).joinToString("\n") { "- ${it.label} (${it.pkg})" + if (it.inspired.isNotBlank()) ", with Atlas's own inspired version" else "" }
        .ifBlank { "The App library is empty. Send Atlas an APK to take one in." }
}
