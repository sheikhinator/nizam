package com.nizam.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import android.graphics.Canvas
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.nizam.app.ui.nav.NizamApp
import com.nizam.app.ui.theme.NizamTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders Atlas's main screens to PNGs on the build server (no phone needed), so the design can be
 * reviewed screen by screen. Run: gradle testDebugUnitTest --tests 'com.nizam.app.Shots'
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Shots(private val route: String, private val dark: Boolean) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun params(): List<Array<Any>> {
            val routes = (System.getenv("SHOT_ROUTES") ?: "chat:home3d,chat:h-answers,chat:h-panel,chat:h-time,chat:h-think,chat:h-geist,chat:h-ink,chat:home3d,chat:g-calc,chat:g-plan,chat:g-spend,chat:g-flow,chat:g-day,chat:g-steps,look,chat:genui,chat:repos,chat:atlas/moments,chat:atlas/hands,chat:atlas/twins,chat:atlas/values,chat:appearance,chat:nx/moneydesk,chat:nx/command,marks,task,tasksheet,chat:duet/plugins,chat:duet/make,chat:duet/computers,chat:mockup,chat:icons,duet,chat:welcome,chat:welcome2,chat:pin,chat:live,chat:map,chat:say,chat:next,chat:finance,chat:today,chat:duet/tasks,chat:nx/being,chat:keys,chat:habits,chat:settings")
                .split(',').map { it.trim() }.filter { it.isNotEmpty() }
            // the cream look is the default now, so most screens are shot in light; a few in dark to check the night palette
            val darkOnes = listOf("chat:h-answers", "chat:h-ink", "chat:h-panel", "chat:home3d", "chat:g-spend", "chat:g-day", "look", "marks", "task", "tasksheet", "chat:duet/plugins", "chat:mockup", "chat:icons", "duet", "chat:finance", "chat:nx/being")
            return routes.map { arrayOf<Any>(it, false) } + darkOnes.filter { it in routes }.map { arrayOf<Any>(it, true) }
        }
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun shot() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val container = AppContainer(app)
        // "style:deck" etc: the home in that UI style
        val styled = route.startsWith("style:")
        com.nizam.app.ui.style.UiStyles.set(app, if (styled) com.nizam.app.ui.style.UiStyle.valueOf(route.removePrefix("style:").uppercase()) else (System.getenv("SHOT_STYLE")?.let { runCatching { com.nizam.app.ui.style.UiStyle.valueOf(it) }.getOrNull() } ?: com.nizam.app.ui.style.UiStyle.CLASSIC))
        if (route == "nx/being" || route == "today" || route == "robots") app.getSharedPreferences("being", 0).edit().putLong("born", System.currentTimeMillis() - 5 * 86_400_000L).putLong("seed", 42L)
            .putString("persona", org.json.JSONObject().put("name", "Bix").put("personality", "cheeky, nosy and kind").put("interests", org.json.JSONArray(listOf("black holes", "pixel art"))).toString())
            .putString("activity", "Studying pixel art").putLong("activity_t", System.currentTimeMillis()).putBoolean("robot_body", true).putLong("seen", System.currentTimeMillis())
            .putString("mind", org.json.JSONObject().put("icon", "📚").put("line", "Studying pixel art").put("why", "I want to get better at it.").toString()).apply()
        // one screen: "chat:finance" is the chat with Atlas showing that screen live in its reply
        if (route.startsWith("chat:")) {
            val r = route.removePrefix("chat:")
            com.nizam.app.feature.duet.DuetStore.load(app)
            com.nizam.app.feature.duet.DuetStore.clear(com.nizam.app.feature.duet.DuetStore.MAIN)
            // the live bar and pins are app-wide, so each shot starts from a clean slate
            if (r != "pin") com.nizam.app.feature.duet.Pins.unpin(app)
            com.nizam.app.ui.design.Island.agentBusy = if (r == "live") "Planning your week" else null
            com.nizam.app.feature.duet.DuetBrain.preview(com.nizam.app.feature.duet.DuetStore.MAIN, null)
            if (r == "live") com.nizam.app.ui.design.FocusTimer.start(25) else com.nizam.app.ui.design.FocusTimer.stop()
            if (r == "welcome" || r == "welcome2") {
                // the first run: Atlas introduces itself in the chat, asks a name, then asks for a key
                app.getSharedPreferences("duet", 0).edit().putString("setup_stage", "").apply()
                kotlinx.coroutines.runBlocking {
                    com.nizam.app.feature.duet.Welcome.start(container)
                    if (r == "welcome2") {
                        com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Sam", fromUser = true)
                        com.nizam.app.feature.duet.Welcome.handle(container, com.nizam.app.feature.duet.DuetStore.MAIN, "Sam")
                    }
                }
            } else if (r == "mockup") {
                // the new look: bubbles both sides, a pinned screen, a question with replies, and Atlas thinking under the mark
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Pin my prayer times", fromUser = true)
                com.nizam.app.feature.duet.DuetBrain.pinWords(app, com.nizam.app.feature.duet.DuetStore.MAIN, "pin prayer times")
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Build 611 is ready with the new icons and the moving mark. Should I merge it?",
                    chips = listOf("Yes", "Not yet"))
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "What's on my plate today?", fromUser = true)
                com.nizam.app.feature.duet.DuetBrain.preview(com.nizam.app.feature.duet.DuetStore.MAIN, "Thinking it through")
            } else if (r == "icons") {
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "change the app icon", fromUser = true)
                com.nizam.app.feature.duet.DuetBrain.iconWords(app, com.nizam.app.feature.duet.DuetStore.MAIN, "change the app icon")
            } else if (r == "pin") {
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "pin prayer times", fromUser = true)
                com.nizam.app.feature.duet.DuetBrain.pinWords(app, com.nizam.app.feature.duet.DuetStore.MAIN, "pin prayer times")
            } else if (r == "live") {
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "start a 25 minute timer", fromUser = true)
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Started. It's in the pill at the top.")
            } else if (r == "map") {
                // the screen map: what each phrase finds, written out so a wrong match is easy to see
                val phrases = listOf("api keys", "api key", "keys", "key", "my api key", "show my money", "money", "spending", "keystone",
                    "settings", "theme", "dark mode", "notes", "new note", "tasks", "to do list", "habits", "prayer times", "namaz",
                    "weather", "brief", "check ins", "what do you know about me", "memory", "vault", "passwords", "today", "my day",
                    "timer", "calculator", "qr code", "debts", "gemini key", "add a task buy milk", "why is my key failing", "open quran")
                val sb = StringBuilder()
                phrases.forEach { p ->
                    val d = com.nizam.app.feature.duet.ScreenMap.direct(p)
                    val top = com.nizam.app.feature.duet.ScreenMap.search(p, 3).joinToString(", ") { "${it.entry.route}(${it.score})" }
                    sb.append("\"").append(p).append("\" → ").append(d?.route ?: "ask the model").append("   [").append(top).append("]\n")
                }
                sb.append("\nentries: ").append(com.nizam.app.feature.duet.ScreenMap.entries.size)
                File(File(System.getProperty("user.dir"), "build/shots").apply { mkdirs() }, "map.txt").writeText(sb.toString())
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, sb.toString().lines().take(24).joinToString("\n"))
            } else if (r == "say") {
                // what the chat does with a short message that only names a screen
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "api keys", fromUser = true)
                com.nizam.app.feature.duet.DuetBrain.direct(com.nizam.app.feature.duet.DuetStore.MAIN, "api keys")
            } else if (r == "next") {
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "hi", fromUser = true)
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Hey! What's on your agenda for today?\n\n```next block:\n[{\"label\": \"Check today's tasks\", \"kind\": \"open\", \"detail\": \"Tasks\"}, {\"label\": \"Plan my day\", \"kind\": \"ask\", \"detail\": \"Plan my day\"}]\n```")
            } else if (r.startsWith("g-") || r == "home3d") {
                // the new answers: live tools, a plan to change, 3D pictures, control marks, and the fresh home
                val D = com.nizam.app.feature.duet.DuetStore
                fun ask(q: String) = D.post(D.MAIN, q, fromUser = true)
                when (r) {
                    "home3d" -> com.nizam.app.feature.genui.KeptTools.add(app, "Laptop savings", org.json.JSONObject("""{"t":"calc","inputs":[{"key":"save","label":"Save a month","min":0,"max":100000,"step":5000,"value":40000,"unit":"Rs"},{"key":"months","label":"Months","min":1,"max":12,"step":1,"value":4}],"result":{"label":"You'd have","expr":"save*months","unit":"Rs","goal":180000,"goal_label":"Laptop"}}"""))
                    "g-calc" -> { ask("Can I afford the Rs 180k laptop by April?")
                        D.post(D.MAIN, "Close. Saving Rs 40,000 a month gets you there in 5 months. Move the sliders to try other plans.")
                        D.post(D.MAIN, "Laptop plan", kind = "genui", payload = """{"title":"Can I afford the laptop?","blocks":[{"t":"calc","inputs":[{"key":"save","label":"Save a month","min":0,"max":100000,"step":5000,"value":40000,"unit":"Rs"},{"key":"months","label":"Months","min":1,"max":12,"step":1,"value":4}],"result":{"label":"You'd have","expr":"save*months","unit":"Rs","goal":180000,"goal_label":"Laptop"}}]}""") }
                    "g-plan" -> { ask("Plan my Saturday")
                        D.post(D.MAIN, "Here's a calm Saturday. Tick, move or drop anything, then add it to Today.")
                        D.post(D.MAIN, "Saturday", kind = "genui", payload = """{"title":"Your Saturday","blocks":[{"t":"plan","items":[{"time":"9:00","text":"Gym","length":"1 h"},{"time":"11:00","text":"Groceries at Imtiaz","length":"45 min"},{"time":"14:00","text":"Atlas build review","length":"90 min"},{"time":"18:00","text":"Dinner with family","length":"2 h"}],"say":"Add these to my Today: {}"}]}""") }
                    "g-spend" -> { ask("Where did my money go this month?")
                        D.post(D.MAIN, "Rs 41,000 this month. Food was the biggest share, then fuel.")
                        D.post(D.MAIN, "Spending", kind = "genui", payload = """{"title":"December spending","blocks":[{"t":"bars3d","unit":"Rs","items":[{"label":"Food","value":14200},{"label":"Fuel","value":9800},{"label":"Bills","value":7600},{"label":"Shopping","value":5400},{"label":"Other","value":4000}]},{"t":"donut3d","centre":"Rs 41k","items":[{"label":"Food","value":14200},{"label":"Fuel","value":9800},{"label":"Bills","value":7600},{"label":"Shopping","value":5400},{"label":"Other","value":4000}]}]}""") }
                    "g-flow" -> { ask("How does a card payment work?")
                        D.post(D.MAIN, "Four hops, in about two seconds. Tap a block to see each one.")
                        D.post(D.MAIN, "Card payment", kind = "genui", payload = """{"title":"How a card payment works","blocks":[{"t":"flow3d","steps":["You tap your card","Card network","Your bank","Shop gets paid"],"notes":["The terminal reads your card and sends the amount.","Visa or Mastercard passes it to your bank.","Your bank checks the balance and says yes.","The money reaches the shop in a day or two."]}]}""") }
                    "g-day" -> { ask("What does my day look like?")
                        D.post(D.MAIN, "Five things today. The review at 2 is the big one.")
                        D.post(D.MAIN, "Today", kind = "genui", payload = """{"title":"Your day","blocks":[{"t":"timeline3d","items":[{"time":"8:30","text":"Breakfast and news","length":"30 min"},{"time":"10:00","text":"Sales planning call","length":"1 h","big":true},{"time":"13:00","text":"Lunch","length":"45 min"},{"time":"14:00","text":"Weekly dashboard","length":"2 h","big":true},{"time":"18:30","text":"Walk","length":"40 min"}]}]}""") }
                    "g-steps" -> { ask("Clean up my downloads and back up the photos")
                        D.post(D.MAIN, "", kind = "card", card = com.nizam.app.feature.duet.DCard("What I did", sections = listOf("✓ Sorted 214 files into 6 folders", "✓ Backed up 1,320 photos", "✕ Couldn't open two broken zips", "◐ Showed a plan to delete 3 GB of old videos", "? Deleting them asks you first", "↶ Folder moves can be undone")))
                        com.nizam.app.feature.duet.DuetBrain.preview(D.MAIN, "Checking the backup") }
                }
            } else if (r.startsWith("h-")) {
                // the harmony build: every look and feature together, on the one chat screen
                val D = com.nizam.app.feature.duet.DuetStore
                val H = com.nizam.app.ui.harmony.Harmony
                H.rightPanel = false; H.timeMap = false; H.replyTo = null
                app.getSharedPreferences("ambience", 0).edit().putString("w", "clear").putInt("t", 24).apply()
                val now = System.currentTimeMillis()
                fun old(t: String, user: Boolean, ago: Long) = D.add(com.nizam.app.feature.duet.DMsg(now - ago, D.MAIN, user, t, at = now - ago))
                D.putTask(com.nizam.app.feature.duet.DTask("h-ready", "Reply to the landlord about the boiler", state = "review"))
                when (r) {
                    "h-answers" -> {
                        old("What was the plan for the Lahore trip?", true, 3 * 86_400_000L)
                        old("Leave Friday at 7, back Sunday night. Hotel near Liberty.", false, 3 * 86_400_000L - 60_000L)
                        D.post(D.MAIN, "How much did I spend on fuel this month?", fromUser = true)
                        D.post(D.MAIN, "Rs 9,800")
                        D.post(D.MAIN, "Log 2 litres of water", fromUser = true)
                        val rec = D.post(D.MAIN, "Logged 2 litres of water for today. That's your goal met.")
                        D.update(rec.id) { it }
                        D.post(D.MAIN, "Will it rain in Islamabad on Saturday?", fromUser = true)
                        val a = D.post(D.MAIN, "Probably not. The forecast shows clear skies most of the day, though there might be a light shower around 6 pm.")
                        D.update(a.id) { it.copy(reaction = "❤️") }
                        D.post(D.MAIN, "Fuel by week", kind = "genui", payload = """{"title":"Fuel by week","blocks":[{"t":"pencil","title":"Fuel by week","kind":"bars","labels":["W1","W2","W3","W4"],"values":[2100,3400,1900,2400]}]}""")
                    }
                    "h-panel" -> {
                        D.post(D.MAIN, "Save this for later https://developer.android.com/compose", fromUser = true)
                        D.post(D.MAIN, "Saved. The dinner bill was Rs 4,200, split three ways.")
                        D.post(D.MAIN, "Call the bank tomorrow at 11 am", fromUser = true)
                        D.post(D.MAIN, "Done. I'll remind you tomorrow at 11 am.")
                        H.rightPanel = true
                    }
                    "h-time" -> {
                        for (d in 1..5) { old("Morning check for day $d", true, d * 86_400_000L); old("Here's your day $d.", false, d * 86_400_000L - 30_000L) }
                        H.timeMap = true
                    }
                    "h-think" -> {
                        D.post(D.MAIN, "Plan my week around the dashboards", fromUser = true)
                        D.putTask(com.nizam.app.feature.duet.DTask("h-work", "Plan the week", state = "working", steps = listOf(
                            com.nizam.app.feature.duet.DStep("Read the calendar", "done"), com.nizam.app.feature.duet.DStep("Find free mornings", "done"),
                            com.nizam.app.feature.duet.DStep("Place the dashboards", "doing"), com.nizam.app.feature.duet.DStep("Send the plan"))))
                        com.nizam.app.feature.duet.DuetBrain.preview(D.MAIN, "Reading your calendar")
                        H.replyTo = "Leave Friday at 7, back Sunday night."
                    }
                    else -> {
                        D.post(D.MAIN, "kal ka plan kya hai yaar", fromUser = true)
                        D.post(D.MAIN, "Kal subah 10 baje sales planning call hai, phir 2 baje weekly dashboard. Shaam ko walk.")
                        D.post(D.MAIN, "## This week\nThree dashboards are due, and the **sales call** moved to Thursday.")
                    }
                }
            } else if (r == "genui") {
                // a reply with sources it cited and a screen made for that answer
                val D = com.nizam.app.feature.duet.DuetStore
                D.post(D.MAIN, "How did my spending go this week against my budget?", fromUser = true)
                D.post(D.MAIN, "You spent Rs 18,400, which is 74% of your weekly budget [1]. Food took the most, mostly two dinners out [2].",
                    payload = org.json.JSONObject().put("sources", org.json.JSONArray()
                        .put(org.json.JSONObject().put("n", 1).put("title", "Money: this week").put("text", "18,400 spent of a 25,000 weekly budget").put("url", "").put("kind", "Money"))
                        .put(org.json.JSONObject().put("n", 2).put("title", "Diary, Thursday").put("text", "Dinner at Monal with Ali, then Bundu Khan on Saturday").put("url", "").put("kind", "Diary"))).toString())
                D.post(D.MAIN, "This week's money", kind = "genui", payload = """{"title":"This week's money","blocks":[
                    {"t":"stats","items":[{"label":"Spent","value":"Rs 18,400","note":"of 25,000"},{"label":"Left","value":"Rs 6,600","note":"3 days to go"}]},
                    {"t":"progress","label":"Budget used","value":0.74},
                    {"t":"bars","items":[{"label":"Food","value":7800},{"label":"Fuel","value":5200},{"label":"Bills","value":3100},{"label":"Other","value":2300}]},
                    {"t":"checklist","items":[{"text":"Cook at home Friday","done":true},{"text":"Skip the Sunday takeaway","done":false}]},
                    {"t":"buttons","items":[{"label":"Set a food limit","say":"set a weekly food limit of 6000"},{"label":"Show last week","say":"compare with last week"}]}]}""")
            } else {
                when (r) {
                    "repos" -> com.nizam.app.feature.repos.RepoStore.put(app, com.nizam.app.feature.repos.RepoModule("excalidraw", "excalidraw/excalidraw", "Excalidraw",
                        "Sketch diagrams that look hand drawn", "web", "a1b2c3d", color = "#6965DB",
                        tools = listOf(com.nizam.app.feature.repos.ModTool("new_drawing", "Start a new drawing"), com.nizam.app.feature.repos.ModTool("export_png", "Save the drawing as a picture"))))
                    "atlas/moments" -> {
                        com.nizam.app.feature.next12.Moments.add(app, "Text Ali about Friday's match", "app", "WhatsApp")
                        com.nizam.app.feature.next12.Moments.add(app, "Ask Sara for the book back", "person", "Sara")
                        com.nizam.app.feature.next12.Moments.add(app, "The car service is due", "words", "car")
                    }
                    "atlas/hands" -> {
                        com.nizam.app.feature.lens.Hands.init(app)
                        com.nizam.app.feature.lens.Hands.add("Your request", "sent", "Sent 1,240 characters to Groq (llama-3.3-70b)", "To answer: plan my week")
                        com.nizam.app.feature.lens.Hands.add("Excalidraw", "blocked", "Tried to reach fonts.example.com. Not allowed, so it didn't.")
                        com.nizam.app.feature.lens.Hands.add("Silent judge", "quiet", "Kept quiet: Weekly summary is ready")
                        com.nizam.app.feature.lens.Hands.add("Gemini", "sent", "Asked to remember something at a moment")
                    }
                    "atlas/twins" -> com.nizam.app.feature.next12.Twins.make(app, "My Civic", "car", "2019 Honda Civic\nLast oil change at 41,200 km in October")
                    "atlas/values" -> com.nizam.app.feature.next12.Values.set(app, listOf("Family", "Health", "Deen", "Building Atlas"))
                }
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Show me " + com.nizam.app.feature.duet.DuetScreens.title(r).lowercase(), fromUser = true)
                com.nizam.app.feature.duet.DuetStore.post(com.nizam.app.feature.duet.DuetStore.MAIN, "Here it is. You can use it right here.")
                com.nizam.app.feature.duet.DuetScreens.show(com.nizam.app.feature.duet.DuetStore.MAIN, r)
            }
        }
        if (route == "task" || route == "tasksheet") {
            // a task under way, the way Duet shows one: the pill at the top, the step chip, and the details sheet
            val D = com.nizam.app.feature.duet.DuetStore
            D.load(app)
            D.deleteTask("shot1")
            val now = System.currentTimeMillis()
            val ups = (1..26).map { com.nizam.app.feature.duet.DUpdate(now - (27 - it) * 600_000L, when (it) {
                26 -> "You asked for the task view to work like Duet's"
                25 -> "You added plugins: connect apps in Atlas the way Duet does"
                24 -> "You said yes to the charcoal look on every screen"
                23 -> "Build 611 is building with the six icons"
                else -> "Step $it finished" }) }
            D.putTask(com.nizam.app.feature.duet.DTask(id = "shot1", title = "Rebuild Atlas to work like Duet", state = "input",
                summary = "Atlas gets Duet's look and way of working with its own name and marks. The six icons and the moving mark are in build 611 on the test branch.",
                steps = listOf(
                    com.nizam.app.feature.duet.DStep("Compare features, look and screenshots", "done"),
                    com.nizam.app.feature.duet.DStep("Merge build 610: waiting for your yes", "doing"),
                    com.nizam.app.feature.duet.DStep("Draw the six icons on a charcoal badge", "done"),
                    com.nizam.app.feature.duet.DStep("Animate the chosen icon in a floating bubble", "done"),
                    com.nizam.app.feature.duet.DStep("Task view with the header pill and details sheet", "doing"),
                    com.nizam.app.feature.duet.DStep("Plugins page with connected apps and search"),
                    com.nizam.app.feature.duet.DStep("Send you the screenshots")),
                updates = ups, question = "Should I merge build 611 into the main Atlas build?", options = listOf("Merge it", "Not yet"),
                request = "Rebuild Atlas to work like Duet"))
            D.post("task:shot1", "also this kind of stuff when a task is undergoing get it?", fromUser = true)
            D.post("task:shot1", "Got it. I'm adding the task pill at the top, the step chip over the input and the details sheet with the checklist.")
            com.nizam.app.feature.duet.DuetBrain.setDoing("task:shot1", "Running a command")
        }
        if (!styled) { com.nizam.app.ui.design.Style.set(app, com.nizam.app.ui.design.Minimal.STYLE); com.nizam.app.ui.design.AmbienceEngine.setOn(app, false) }
        if (route == "chat:h-geist") com.nizam.app.ui.design.Style.update(app) { it.copy(font = "Geist") }
        com.nizam.app.ui.design.AtlasTone.load(app)
        com.nizam.app.ui.design.AtlasTone.setDark(app, if (route == "chat:h-ink") "cream_ink" else "cream_night")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NizamTheme(darkTheme = dark) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    if (route == "robots") androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF0B0E1A)).padding(8.dp)) {
                        val looks = listOf(com.nizam.app.feature.being.Look(0, 0, 0, 1, 200f, 30f, 170f), com.nizam.app.feature.being.Look(1, 1, 1, 4, 120f, 300f, 45f), com.nizam.app.feature.being.Look(2, 2, 2, 3, 20f, 200f, 300f))
                        val poses = com.nizam.app.feature.being.Pose.values().toList()
                        val faces = com.nizam.app.feature.being.Face.values().toList()
                        poses.chunked(6).forEachIndexed { row, chunk -> androidx.compose.foundation.layout.Row {
                            chunk.forEachIndexed { i, p -> androidx.compose.foundation.layout.Box(Modifier.padding(4.dp).background(androidx.compose.ui.graphics.Color(0xFF1A1630)).padding(2.dp)) {
                                com.nizam.app.feature.being.Robot(looks[(row + i) % 3], p, faces[(row * 6 + i) % faces.size], Modifier.padding(0.dp).then(Modifier.size(58.dp, 82.dp))) } }
                        } }
                        androidx.compose.foundation.layout.Row { faces.take(7).forEach { f -> com.nizam.app.feature.being.Robot(looks[0], com.nizam.app.feature.being.Pose.IDLE, f, Modifier.padding(2.dp).size(54.dp, 76.dp)) } }
                        androidx.compose.foundation.layout.Row { faces.drop(7).forEach { f -> com.nizam.app.feature.being.Robot(looks[1], com.nizam.app.feature.being.Pose.IDLE, f, Modifier.padding(2.dp).size(54.dp, 76.dp)) } }
                        com.nizam.app.feature.being.Robot(looks[2], com.nizam.app.feature.being.Pose.WAVE, com.nizam.app.feature.being.Face.HAPPY, Modifier.size(140.dp, 196.dp))
                    } else if (route == "look") com.nizam.app.ui.design.LookBody(Modifier.fillMaxSize())
                    else if (route == "marks") androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().padding(16.dp)) {
                        // every mark in every state: idle, thinking, working, done
                        androidx.compose.material3.Text("Idle · Thinking · Working · Done", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        com.nizam.app.feature.icon.AtlasGlyphs.ALL.forEach { g ->
                            androidx.compose.foundation.layout.Row(Modifier.padding(vertical = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                com.nizam.app.ui.style.MarkState.values().forEach { st ->
                                    com.nizam.app.ui.style.AtlasBubble(st, 64.dp, Modifier.padding(end = 14.dp), shape = g.key)
                                }
                                androidx.compose.material3.Text(g.name, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                        com.nizam.app.ui.style.AtlasBubbleWithStatus(com.nizam.app.ui.style.MarkState.THINKING, "Thinking it through", 56.dp, onClick = {})
                    } else if (route == "task") com.nizam.app.feature.duet.DuetTaskPage(container, "shot1", {}, {})
                    else if (route == "tasksheet") androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(top = 40.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow, androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 22.dp)) {
                        com.nizam.app.feature.duet.DuetStore.task("shot1")?.let { t -> com.nizam.app.feature.duet.TaskDetails(t, {}, {}) { } }
                    } else if (route.startsWith("rich")) androidx.compose.foundation.layout.Box(Modifier.padding(18.dp)) {
                        com.nizam.app.ui.components.ChatText(if (route == "rich") RICH_A else RICH_B)
                    } else NizamApp(container, startRoute = if (styled) com.nizam.app.ui.nav.Routes.TODAY else route)
                }
            }
        }
        repeat(30) { rule.mainClock.advanceTimeBy(100) }
        // copy the window's hardware-rendered pixels; waiting for "idle" never ends on screens with living animations
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        var done = false
        android.view.PixelCopy.request(rule.activity.window, bmp, { done = true }, android.os.Handler(android.os.Looper.getMainLooper()))
        repeat(50) { if (!done) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); rule.mainClock.advanceTimeBy(16) } }
        val dir = File(System.getProperty("user.dir"), "build/shots").apply { mkdirs() }
        File(dir, "${route.replace('/', '_').replace(':', '_')}-${if (dark) "dark" else "light"}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private const val RICH_A = """## Freelance writing start-up
You can start for about **Rs 9,200** and break even in the *second* month.

| Item | Cost (Rs) | Note |
|---|---|---|
| Domain & hosting | 2,500 | .pk domain |
| Branding | 3,500 | Fiverr designer |
| Accounting app | 1,200 | Monthly |
| Total | 7,200 | |

> [!TIP]
> Start with three sample articles in your niche before pitching.

```chart
{"type":"bar","title":"Monthly income plan","unit":"Rs","labels":["Month 1","Month 2","Month 3"],"values":[15000,32000,55000]}
```

```stats
[{"label":"Start-up cost","value":"Rs 9.2k"},{"label":"Break-even","value":"Month 2","note":"at 4 clients"}]
```"""

private const val RICH_B = """### How a client order flows
```mermaid
flowchart TD
A[Client brief] --> B{Clear?}
B -->|yes| C[Write draft]
B -->|no| D[Ask questions]
C --> E((Deliver))
```

```chart
{"type":"donut","title":"Where your time goes","labels":["Writing","Research","Admin"],"values":[60,25,15]}
```

```timeline
[{"when":"Week 1","title":"Portfolio","detail":"Three samples"},{"when":"Week 2","title":"Pitch 10 clients"},{"when":"Month 2","title":"Raise rates"}]
```

- [x] Register domain
- [ ] Open bank account

```next
[{"label":"Add pitch task for Monday","kind":"do","detail":"Add a task: pitch 10 clients, due next Monday"},{"label":"Open Tasks","kind":"open","detail":"Tasks"},{"label":"Search freelance rates","kind":"search","detail":"freelance writing rates Pakistan 2026"},{"label":"Draft my pitch email","kind":"ask","detail":"Draft a short pitch email for my writing services"}]
```"""
