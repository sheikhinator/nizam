package com.nizam.app.feature.living

import android.content.Context
import com.nizam.app.AppContainer
import com.nizam.app.feature.linux.LinuxEnv
import java.io.File

/**
 * Atlas's hidden engines, all on its own Linux computer (Ubuntu under proot, already part of Atlas).
 * Each engine is open-source software installed the first time Atlas needs it. Atlas uses them itself:
 * it writes a small script for the job, runs it, reads the error if any and fixes it, and hands back the result.
 * The user never sees a terminal unless they ask.
 */
object Engines {

    data class Engine(val id: String, val title: String, val about: String, val apt: List<String> = emptyList(), val pip: List<String> = emptyList(),
                      val setup: String = "", val heavy: Boolean = false, val hint: String = "")

    val ALL = listOf(
        Engine("python", "Python", "general scripting, files, web requests", listOf("python3", "python3-pip", "python3-venv", "curl", "unzip", "git")),
        Engine("node", "Node.js", "JavaScript tools and web builds", listOf("nodejs", "npm")),
        Engine("media", "FFmpeg", "cut, join, convert and shrink audio and video, extract frames", listOf("ffmpeg"), hint = "use ffmpeg on the command line"),
        Engine("data", "DuckDB and pandas", "query CSV, Excel, JSON and Parquet with SQL, clean and reshape data", pip = listOf("duckdb", "pandas", "openpyxl"),
            hint = "use duckdb.sql(...) and pandas"),
        Engine("office", "Office files", "read and write Word, Excel, PowerPoint and PDF", pip = listOf("python-docx", "openpyxl", "python-pptx", "pypdf", "reportlab"),
            hint = "python-docx, openpyxl, python-pptx, pypdf, reportlab"),
        Engine("maths", "SymPy", "exact maths: algebra, calculus, equations, units", pip = listOf("sympy"), hint = "print exact results with sympy"),
        Engine("ocr", "Tesseract", "read text in pictures and scanned pages, offline", listOf("tesseract-ocr", "tesseract-ocr-urd", "tesseract-ocr-ara"), hint = "tesseract image out -l eng+urd"),
        Engine("speech", "Whisper", "turn speech in audio or video into text, offline", pip = listOf("faster-whisper"), heavy = true,
            hint = "from faster_whisper import WhisperModel; WhisperModel('base', device='cpu', compute_type='int8')"),
        Engine("voice", "Piper", "read text aloud in a natural voice, offline", pip = listOf("piper-tts"), heavy = true,
            hint = "download a voice from huggingface rhasspy/piper-voices on first use, then piper --model voice.onnx --output_file out.wav"),
        Engine("translate", "Argos Translate", "translate between languages offline", pip = listOf("argostranslate"), heavy = true,
            hint = "argostranslate.package.update_package_index(); install the pair needed, then argostranslate.translate.translate(text, from, to)"),
        Engine("forecast", "Forecasting", "forecast a series (sales, spending, weight) with seasons", pip = listOf("statsforecast", "pandas"), heavy = true,
            hint = "statsforecast AutoETS / AutoARIMA"),
        Engine("plan", "OR-Tools", "find the best plan: schedules, routes, shifts, budgets, assignments", pip = listOf("ortools"), hint = "ortools cp_model or linear solver"),
        Engine("code", "Tree-sitter", "understand code: functions, classes, calls, in any language", pip = listOf("tree-sitter", "tree-sitter-language-pack"),
            hint = "from tree_sitter_language_pack import get_parser"),
        Engine("docs", "Document reader", "turn PDFs, Word and web pages into clean text and tables", pip = listOf("pypdf", "pdfplumber", "python-docx", "beautifulsoup4", "lxml"),
            hint = "pdfplumber for tables"),
        Engine("charts", "Dashboards", "make charts and dashboards as HTML (ECharts) or pictures", pip = listOf("pyecharts", "matplotlib"), hint = "pyecharts renders HTML; matplotlib for PNG"),
        Engine("audio", "Audio tools", "clean noise, find a song's fingerprint, split voice from music", listOf("ffmpeg", "libchromaprint-tools", "sox"),
            pip = listOf("noisereduce", "soundfile"), hint = "fpcalc for fingerprints, noisereduce for noise"),
        Engine("vision", "Eyes", "sharpen, remove backgrounds, detect objects, compare pictures", pip = listOf("pillow", "opencv-python-headless", "rembg[cpu]"), heavy = true,
            hint = "rembg.remove for backgrounds, cv2 for the rest"),
        Engine("video", "Video watcher", "find scenes in a video and what is said in each", listOf("ffmpeg"), pip = listOf("scenedetect[opencv-headless]", "faster-whisper"), heavy = true,
            hint = "scenedetect.detect(path, ContentDetector()) then whisper on the audio"),
        Engine("backup", "Encrypted backup", "back up with restic and copy to clouds with rclone", listOf("restic", "rclone")),
        Engine("mail", "Any mail and calendar", "IMAP and SMTP mail, CalDAV and CardDAV calendars and contacts", pip = listOf("imap-tools", "caldav", "vobject"),
            hint = "reading only unless the user said yes to sending; never print passwords"),
        Engine("clean", "Data cleaner", "fix messy tables: dates, duplicates, spellings, blanks", pip = listOf("pandas", "rapidfuzz")),
        Engine("unusual", "Spots the unusual", "find odd values in spending, health or usage data", pip = listOf("pandas", "scikit-learn"), hint = "IsolationForest or robust z-scores"),
        Engine("barcode", "Barcodes and products", "read barcodes and look products up in open databases", listOf("zbar-tools"), pip = listOf("requests"),
            hint = "zbarimg; Open Food Facts API world.openfoodfacts.org/api/v2/product/<code>.json"),
        Engine("maps", "Maps and routes", "places, addresses and routes from OpenStreetMap", pip = listOf("requests", "geopy"),
            hint = "Nominatim for places (1 request a second, with a User-Agent), OSRM router.project-osrm.org for routes; use the user's location only if they gave it"),
        Engine("image", "Image maker", "make pictures from a description, offline (slow on a phone)", pip = listOf("onnxruntime", "pillow"), heavy = true,
            hint = "prefer a small ONNX model; tell the user it can take many minutes"),
        Engine("tor", "Tor", "private network route", listOf("tor", "obfs4proxy")),
        Engine("java", "Java and Kotlin", "build Java and Kotlin programs and Android parts", listOf("openjdk-17-jdk-headless", "kotlin", "unzip", "zip")),
        Engine("native", "C, Rust and Go", "build native programs", listOf("build-essential", "rustc", "cargo", "golang-go")),
        Engine("android", "Android build kit", "package Android apps: aapt, apksigner, zipalign, android.jar",
            listOf("openjdk-17-jdk-headless", "aapt", "apksigner", "zipalign", "android-sdk-platform-23", "unzip", "zip")),
        Engine("jadx", "APK reader", "decompile an APK to see its screens, code and resources", listOf("openjdk-17-jre-headless", "unzip", "curl", "python3"),
            setup = "test -x /opt/jadx/bin/jadx || (cd /tmp && curl -sL \$(curl -s https://api.github.com/repos/skylot/jadx/releases/latest | python3 -c \"import sys,json; print([a['browser_download_url'] for a in json.load(sys.stdin)['assets'] if a['name'].startswith('jadx-') and a['name'].endswith('.zip') and 'gui' not in a['name']][0])\") -o jadx.zip && mkdir -p /opt/jadx && unzip -oq jadx.zip -d /opt/jadx && chmod +x /opt/jadx/bin/jadx)"),
        Engine("clamav", "ClamAV", "deep virus scan with the open ClamAV database", listOf("clamav"), setup = "freshclam --quiet || true", heavy = true),
        Engine("search", "Own search index", "keep and search Atlas's own index of pages it has read", pip = listOf("whoosh"))
    )

    fun find(id: String) = ALL.firstOrNull { it.id == id || it.title.equals(id, true) }

    private fun mark(c: Context, id: String) = File(c.filesDir, "living/engines/$id.ok").apply { parentFile?.mkdirs() }
    fun ready(c: Context, id: String) = mark(c, id).exists()

    /** Ubuntu, installed the first time an engine is needed. */
    suspend fun linux(c: Context): LinuxEnv.Distro? {
        if (!LinuxEnv.available(c)) return null
        val d = LinuxEnv.Distro.UBUNTU
        if (!LinuxEnv.installed(c, d)) { if (!LinuxEnv.install(c, d)) return null }
        return d
    }

    /** Installs an engine the first time; afterwards returns at once. Null means ready; otherwise the reason it isn't. */
    suspend fun ensure(c: Context, e: Engine): String? {
        if (ready(c, e.id)) return null
        val d = linux(c) ?: return "Atlas's Linux computer couldn't be set up on this phone."
        val steps = buildList {
            if (e.apt.isNotEmpty()) add("(apt-get update -qq || true) && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq ${e.apt.joinToString(" ")}")
            if (e.pip.isNotEmpty()) {
                if (!ready(c, "python")) add("DEBIAN_FRONTEND=noninteractive apt-get install -y -qq python3 python3-pip")
                add("pip3 install -q --break-system-packages ${e.pip.joinToString(" ") { "'$it'" }}")
            }
            if (e.setup.isNotBlank()) add(e.setup)
        }
        for (s in steps) {
            val r = LinuxEnv.run(c, s, "/root", timeoutSec = if (e.heavy) 1800 else 900, distro = d)
            if (r.code != 0) return "Installing ${e.title} failed: " + r.out.takeLast(400)
        }
        mark(c, e.id).writeText(System.currentTimeMillis().toString())
        Vault.of(c).log("engine", "Installed ${e.title}")
        return null
    }

    suspend fun shell(c: Context, cmd: String, timeoutSec: Long = 300): LinuxEnv.Run {
        val d = linux(c) ?: return LinuxEnv.Run(127, "Atlas's Linux computer isn't available on this phone.", false)
        return LinuxEnv.run(c, cmd, "/root/projects", timeoutSec, d)
    }

    /** A throwaway space for trying code: its own folder, a time limit, nothing of the user's in reach. */
    suspend fun sandbox(c: Context, python: String, timeoutSec: Long = 60): LinuxEnv.Run {
        find("python")?.let { ensure(c, it) }
        val dir = File(LinuxEnv.projects(c), "sandbox/${System.currentTimeMillis()}").apply { mkdirs() }
        File(dir, "try.py").writeText(python)
        val r = shell(c, "cd /root/projects/sandbox/${dir.name} && timeout ${timeoutSec}s python3 try.py", timeoutSec + 10)
        dir.deleteRecursively()
        return r
    }

    /** Where an engine's results go, inside Atlas's files and readable from Linux. */
    fun outDir(c: Context): Pair<File, String> {
        val name = "out/" + System.currentTimeMillis()
        return File(LinuxEnv.projects(c), name).apply { mkdirs() } to "/root/projects/$name"
    }

    /** Puts a phone file where Linux can see it, and returns its Linux path. */
    fun bring(c: Context, f: File): String {
        if (f.path.startsWith(LinuxEnv.projects(c).path)) return "/root/projects/" + f.path.removePrefix(LinuxEnv.projects(c).path).trimStart('/')
        val dir = File(LinuxEnv.projects(c), "in").apply { mkdirs() }
        val dest = File(dir, f.name)
        if (dest.path != f.path) f.copyTo(dest, overwrite = true)
        return "/root/projects/in/${f.name}"
    }

    data class Done(val ok: Boolean, val text: String, val files: List<File>)

    /**
     * Does a job with an engine: Atlas writes the script, runs it, and fixes it from the error up to twice.
     * Files the job makes land in Atlas's files and come back as a list.
     */
    suspend fun run(container: AppContainer, engineId: String, task: String, inputs: List<File> = emptyList()): Done {
        val c = container.appContext
        val e = find(engineId) ?: pick(task) ?: return Done(false, "No engine fits that.", emptyList())
        ensure(c, ALL.first { it.id == "python" })?.let { return Done(false, it, emptyList()) }
        ensure(c, e)?.let { return Done(false, it, emptyList()) }
        val (outHost, outLinux) = outDir(c)
        val inPaths = inputs.map { bring(c, it) }
        var script = ""
        var last = ""
        for (attempt in 0..2) {
            val prompt = buildString {
                append("Write one Python 3 script for this job, to run on Ubuntu (arm64) with these tools installed: ${e.title} (${e.about}). ")
                if (e.hint.isNotBlank()) append("Hint: ${e.hint}. ")
                append("You may call command-line tools with subprocess. Save every file you make in $outLinux. Print a short plain summary of the result at the end.\n")
                if (inPaths.isNotEmpty()) append("Input files: ${inPaths.joinToString()}\n")
                append("Job: $task\n")
                if (attempt > 0) append("\nThe last script failed. Script:\n```python\n$script\n```\nError:\n${last.takeLast(1500)}\nFix it.")
                append("\nReply with only a ```python block.")
            }
            val raw = Growth.quietly { com.nizam.app.net.Ai.generate(container.settingsRepository, prompt, "[[code-agent]] You write correct, safe scripts. Never delete files outside $outLinux. Never print secrets.", 2500) }
            script = Regex("```(?:python|py)?\\s*\\n([\\s\\S]*?)```").find(raw)?.groupValues?.get(1) ?: raw
            val f = File(outHost, "job.py"); f.writeText(script)
            val r = shell(c, "cd $outLinux && python3 job.py", if (e.heavy) 1800 else 600)
            last = r.out
            if (r.code == 0) {
                val made = outHost.walkTopDown().filter { it.isFile && it.name != "job.py" }.toList()
                Vault.of(c).log("engine", "${e.title}: ${task.take(120)}")
                return Done(true, r.out.trim().takeLast(1500).ifBlank { "Done." }, made)
            }
        }
        Growth.gap(c, "${e.title}: ${task.take(120)}", "engine failed")
        Vault.of(c).log("fail", "engine ${e.id}: ${task.take(100)} | ${last.takeLast(200)}")
        return Done(false, "${e.title} couldn't finish that: " + last.trim().takeLast(500), emptyList())
    }

    /** The engine a plain-words job needs. */
    fun pick(task: String): Engine? {
        val t = task.lowercase()
        val id = when {
            Regex("video|mp4|mkv|trim|clip|frames|gif").containsMatchIn(t) && Regex("scene|what happens|watch").containsMatchIn(t) -> "video"
            Regex("video|audio|mp3|mp4|convert|compress|trim|ffmpeg").containsMatchIn(t) -> "media"
            Regex("transcri|speech to text|what.*said").containsMatchIn(t) -> "speech"
            Regex("read aloud|text to speech|voice over").containsMatchIn(t) -> "voice"
            Regex("translat").containsMatchIn(t) -> "translate"
            Regex("forecast|predict|next month").containsMatchIn(t) -> "forecast"
            Regex("schedule|roster|optimi|best route|assign").containsMatchIn(t) -> "plan"
            Regex("integral|derivative|solve|equation|simplif|algebra").containsMatchIn(t) -> "maths"
            Regex("ocr|scanned|text in (the|this) (picture|photo|image)").containsMatchIn(t) -> "ocr"
            Regex("word|docx|excel|xlsx|powerpoint|pptx|pdf").containsMatchIn(t) -> "office"
            Regex("chart|graph|dashboard|plot").containsMatchIn(t) -> "charts"
            Regex("csv|sql|table|dataset|parquet").containsMatchIn(t) -> "data"
            Regex("background|sharpen|photo|picture|image").containsMatchIn(t) -> "vision"
            Regex("unusual|anomal|odd|outlier").containsMatchIn(t) -> "unusual"
            Regex("barcode|qr|product").containsMatchIn(t) -> "barcode"
            Regex("route|directions|address|map").containsMatchIn(t) -> "maps"
            Regex("backup|restic|rclone").containsMatchIn(t) -> "backup"
            Regex("clean|duplicate|messy").containsMatchIn(t) -> "clean"
            Regex("code|function|class|repo").containsMatchIn(t) -> "code"
            else -> "python"
        }
        return find(id)
    }

    fun list(): String = ALL.joinToString("; ") { "${it.id} (${it.about})" }
}
