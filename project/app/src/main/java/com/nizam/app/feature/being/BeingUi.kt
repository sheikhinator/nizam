package com.nizam.app.feature.being

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.AppContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
private fun Pill(t: String, on: Boolean, onClick: () -> Unit) =
    Text(t, Modifier.clip(RoundedCornerShape(50)).background(if (on) BP.glow else BP.panel).border(1.dp, BP.line, RoundedCornerShape(50)).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 6.dp), color = if (on) BP.onGlow else BP.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Card(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(com.nizam.app.ui.design.labShape(16.dp)).background(BP.panel).border(1.dp, BP.line, com.nizam.app.ui.design.labShape(16.dp))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable private fun Small(t: String) = Text(t, color = BP.dim, fontSize = 11.sp, fontFamily = BP.mono)

private val KIND_LABEL = mapOf("tool" to "🛠 Tool", "learn" to "📚 Lesson", "art" to "🎨 Painting", "story" to "📖 Story", "poem" to "✒ Poem", "song" to "🎵 Song", "joke" to "😂 Jokes",
    "invention" to "💡 Invention", "comic" to "🗯 Comic", "project" to "🗂 Project", "pc" to "💻 On its PC", "news" to "📰 News")

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BeingScreen(container: AppContainer, onOpen: (String) -> Unit) {
    val c = LocalContext.current
    val scope = com.nizam.app.ui.design.rememberSafeScope()
    val v = Being.version
    var busy by remember { mutableStateOf(false) }
    var mindOpen by remember { mutableStateOf(false) }
    var world by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { BeingVoice.ensure(c); Being.upgradeBody(c); Being.visited(c); Being.liveNow(c) } }
    LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { while (true) { delay(20_000); Being.liveIfDue(c); Being.version++ } } }

    if (!Being.born(c)) {
        Column(Modifier.fillMaxSize().background(BP.bg).padding(24.dp), verticalArrangement = Arrangement.Center) {
            Card {
                Text("🥚", fontSize = 48.sp)
                Text("Something is about to hatch inside Atlas.", color = BP.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("A little robot that picks its own name, personality and voice, and lives its own life here: exploring, learning and making things. It never sees your data.", color = BP.dim)
                Text(if (busy) "Hatching…" else "Let it hatch", Modifier.clip(com.nizam.app.ui.design.labShape(12.dp)).background(BP.glow).clickable(enabled = !busy) {
                    busy = true; scope.launch { runCatching { Being.birth(container, c) }; busy = false; Being.version++ }
                }.padding(horizontal = 18.dp, vertical = 10.dp), color = BP.onGlow, fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    var said by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val items = remember(v, sending) { lifeline(c) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(items.size, sending) { com.nizam.app.ui.design.guard { if (items.isNotEmpty()) list.animateScrollToItem(items.size + (if (sending) 1 else 0)) } }
    fun send() {
        val t = said.trim(); if (t.isBlank() || sending) return
        said = ""; sending = true
        scope.launch { runCatching { Being.talk(container, c, t) }; sending = false; Being.version++ }
    }
    val look = remember(v) { Body.look(c) }
    val activity = remember(v) { Being.activity(c) }

    Column(Modifier.fillMaxSize().background(BP.bg).imePadding()) {
        // who it is and what it's doing, like a contact at the top of a chat
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(androidx.compose.foundation.shape.CircleShape).background(BP.bubble), contentAlignment = Alignment.Center) {
                Robot(look, Pose.IDLE, if (Being.sleeping(c)) Face.ASLEEP else Face.NORMAL, Modifier.size(28.dp, 38.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).clickable { mindOpen = true }) {
                Text(Being.name(c), color = BP.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(status(activity), color = BP.dim, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Text("Its world", Modifier.clip(RoundedCornerShape(50)).border(1.dp, BP.line, RoundedCornerShape(50)).clickable { world = "Made" }
                .padding(horizontal = 14.dp, vertical = 8.dp), color = BP.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        // its room, lit by the real time of day; tap it to poke, hold to pick it up
        RoomScene(container, 168.dp, 62.dp, Mode.ROOM, Modifier.padding(horizontal = 16.dp))

        // one conversation: what you say, what it says, and what it does with its day
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (items.isEmpty()) item("hint") {
                Text("Say hi to ${Being.name(c)}. Tap it in its room to poke it, double-tap to make it jump, or hold to pick it up. What it finds, makes and dreams shows up here.",
                    color = BP.dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
            }
            items.forEach { e -> item(e.key) { LifeRow(e, look, onOpen) } }
            if (sending) item("typing") { LifeRow(LifeItem("typing", System.currentTimeMillis(), "talk", "•  •  •", me = false, emotion = "thinking"), look, onOpen) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(said, { said = it }, Modifier.weight(1f), maxLines = 4, placeholder = { Text("Message ${Being.name(c)}", color = BP.dim) },
                shape = RoundedCornerShape(24.dp), trailingIcon = { com.nizam.app.feature.nx.MicButton({ heard -> said = heard }) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send() }),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedTextColor = BP.text, unfocusedTextColor = BP.text, focusedBorderColor = BP.glow,
                    unfocusedBorderColor = BP.line, cursorColor = BP.glow, focusedContainerColor = BP.panel, unfocusedContainerColor = BP.panel))
            Spacer(Modifier.width(8.dp))
            val can = said.isNotBlank() && !sending
            Box(Modifier.size(46.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (can) BP.glow else BP.line).clickable(enabled = can) { send() },
                contentAlignment = Alignment.Center) { Text("➤", color = BP.onGlow, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        }
    }

    world?.let { tab ->
        androidx.compose.material3.ModalBottomSheet({ world = null }, containerColor = BP.bg) {
            LazyColumn(Modifier.fillMaxWidth().height(620.dp), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item("who") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(Being.name(c), color = BP.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("${Being.stage(c)} · ${Being.ageDays(c)} ${if (Being.ageDays(c) == 1) "day" else "days"} old", color = BP.dim, fontSize = 13.sp)
                        Text(remember(v) { Being.persona(c).optString("personality") }, color = BP.text, fontSize = 14.sp)
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("🏠 3D home", false) { world = null; onOpen("nx/being3d") }
                            Pill("🔓 Freedom", false) { world = null; onOpen("nx/beingfreedom") }
                            Pill("💭 How it thinks", false) { mindOpen = true }
                        }
                    }
                }
                item("tabs") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WORLD_TABS.forEach { t -> Pill(t, tab == t) { world = t } }
                    }
                }
                item("page") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { WorldPage(tab, c, v, onOpen) { mindOpen = true } } }
            }
        }
    }
    if (mindOpen) MindDialog { mindOpen = false }
}

private val WORLD_TABS = listOf("Made", "Skills", "Mind", "Feelings", "Finds", "Notes", "Room", "Changes", "Asks", "Settings")

/** One plain line for what it's doing, the way a messenger shows "typing" or "last seen". */
private fun status(a: String) = when {
    a.startsWith("Resting to save") -> a
    a.startsWith("Sleeping") -> "Asleep"
    a.isBlank() -> "Around"
    else -> a
}

@Composable
private fun WorldPage(tab: String, c: android.content.Context, v: Int, onOpen: (String) -> Unit, openMind: () -> Unit) {
    when (tab) {
        "Feelings" -> {
            Card {
                Being.DRIVES.forEach { k -> MiniBar(Being.DRIVE_NAMES[k] ?: k, remember(v) { Being.drive(c, k) }, when (k) { "energy" -> Color(0xFF7CF29C); "curiosity" -> BP.glow; "hunger" -> BP.warm; "mood" -> Color(0xFFFF8AD8); else -> Color(0xFFB39DFF) }) }
                Text(remember(v) { Being.persona(c).optString("personality") }, color = BP.dim, fontSize = 12.sp)
            }
        }
        "Mind" -> {
            val pr = remember(v) { Being.persona(c) }
            Card(onClick = { openMind() }) { Text("What it's thinking now", color = BP.glow, fontWeight = FontWeight.SemiBold)
                Text(remember(v) { Being.mind(c).let { "${it.optString("icon")} ${it.optString("line")}\n${it.optString("why")}" } }, color = BP.text, fontSize = 13.sp)
                Text("See its whole reasoning ›", color = BP.glow, fontSize = 12.sp) }
            Card { Text("Who it is", color = BP.glow, fontWeight = FontWeight.SemiBold); Text(pr.optString("personality"), color = BP.text, fontSize = 13.sp)
                Text("Its dream: ${pr.optString("dream")}", color = BP.warm, fontSize = 12.sp)
                Text("Into right now: " + Being.interests(c).joinToString("  ·  "), color = BP.text, fontSize = 13.sp) }
            val preds = remember(v) { Being.predictions(c).all().sortedByDescending { it.optLong("t") }.take(9) }
            if (preds.isNotEmpty()) Card { Text("Its bets about the world this week", color = BP.glow, fontWeight = FontWeight.SemiBold)
                preds.forEach { p -> Text("${when (p.optString("result")) { "right" -> "✓"; "wrong" -> "✗"; "unclear" -> "?"; else -> "…" }}  ${p.optString("text")}", color = BP.text, fontSize = 13.sp) } }
            remember(v) { Being.minds(c).all().sortedByDescending { it.optLong("t") }.take(25) }.forEach { m ->
                Card { Row { Text(m.optString("icon"), fontSize = 18.sp, modifier = Modifier.width(30.dp)); Column(Modifier.weight(1f)) {
                    Text(m.optString("line"), color = BP.text, fontSize = 13.sp, fontWeight = FontWeight.Medium); Text(m.optString("why"), color = BP.dim, fontSize = 12.sp) }
                    Small(ago(m.optLong("t"))) } } }
            Small("Thoughts today: ${Being.thoughtsToday(c)} of ${Being.budget(c)}")
        }
        "Made" -> {
            val all = remember(v) { World.works(c).all().sortedByDescending { it.optLong("t") } }
            var kind by remember { mutableStateOf("all") }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf("all") + all.map { it.optString("kind") }.distinct()).forEach { k -> Pill(if (k == "all") "Everything" else KIND_LABEL[k] ?: k, kind == k) { kind = k } }
            }
            if (all.isEmpty()) Text("It hasn't made anything yet. It uses Atlas's tools, paints, writes, learns and runs things on its own PC as it lives.", color = BP.dim)
            all.filter { kind == "all" || it.optString("kind") == kind }.take(40).forEach { w -> WorkCard(w, onOpen) }
        }
        "Skills" -> {
            val sk = remember(v) { World.skills(c).entries.sortedByDescending { it.value } }
            Card { Text("Skills it's learning", color = BP.glow, fontWeight = FontWeight.SemiBold)
                if (sk.isEmpty()) Text("Nothing yet.", color = BP.dim)
                sk.forEach { (k, x) -> val lv = World.level(x); val next = lv * lv * 3; val prev = (lv - 1) * (lv - 1) * 3
                    MiniBar("$k · Lv $lv", ((x - prev).toFloat() / (next - prev).coerceAtLeast(1)), BP.warm, label = "$x xp") } }
            remember(v) { World.projects(c).all().sortedByDescending { it.optLong("t") } }.forEach { pj ->
                val steps = pj.optJSONArray("steps"); val n = steps?.length() ?: 0; val d = pj.optInt("done")
                Card { Text("🗂 ${pj.optString("title")}", color = BP.text, fontWeight = FontWeight.SemiBold)
                    Text(pj.optString("goal"), color = BP.dim, fontSize = 12.sp)
                    MiniBar(if (pj.optString("state") == "done") "Finished" else "Step $d of $n", if (n == 0) 0f else d.toFloat() / n, if (pj.optString("state") == "done") Color(0xFF7CF29C) else BP.glow, label = "${if (n == 0) 0 else d * 100 / n}%")
                    for (i in 0 until n) Text("${if (i < d) "✓" else "○"}  ${steps!!.optString(i)}", color = if (i < d) BP.text else BP.dim, fontSize = 13.sp)
                    val log = pj.optJSONArray("log")
                    if (log != null && log.length() > 0) Text(log.optJSONObject(log.length() - 1)?.optString("did").orEmpty(), color = BP.warm, fontSize = 12.sp) }
            }
        }
        "Finds" -> { val l = remember(v) { Being.finds(c).all().sortedByDescending { it.optLong("t") } }
            if (l.isEmpty()) Text("It hasn't gone exploring yet.", color = BP.dim)
            l.forEach { f -> Card { Text(f.optString("title"), color = BP.glow, fontWeight = FontWeight.SemiBold); Text(f.optString("find"), color = BP.text, fontSize = 13.sp)
                Small("${f.optString("source")} · while curious about ${f.optString("topic")} · ${ago(f.optLong("t"))}")
                if (f.optString("why").isNotBlank()) Text("Why it loved it: ${f.optString("why")}", color = BP.warm, fontSize = 12.sp) } } }
        "Notes" -> { val l = remember(v) { World.notes(c).all().sortedByDescending { it.optLong("t") } }
            if (l.isEmpty()) Text("It leaves sticky notes on Atlas's screens as it wanders. None yet.", color = BP.dim)
            l.forEach { n -> Card(onClick = { onOpen(n.optString("route")) }) { Text("📝 ${n.optString("title")}", color = BP.text, fontWeight = FontWeight.Medium)
                Text(n.optString("text"), color = BP.dim, fontSize = 13.sp); Small(ago(n.optLong("t")) + if (n.optBoolean("seen")) " · read" else " · waiting there for you") } } }
        "Home" -> remember(v) { Being.home(c).all().sortedByDescending { it.optLong("t") } }.forEach { i ->
            Card { Row { Text(i.optString("emoji"), fontSize = 26.sp, modifier = Modifier.width(44.dp))
                Column { Text(i.optString("name"), color = BP.text, fontWeight = FontWeight.Medium); Text(i.optString("why"), color = BP.dim, fontSize = 12.sp) } } } }
        "Changes" -> remember(v) { Being.evolution(c).all().sortedByDescending { it.optLong("t") } }.forEach { e ->
            Card { Text(e.optString("what"), color = BP.text, fontWeight = FontWeight.Medium); Text(e.optString("why"), color = BP.dim, fontSize = 12.sp); Small(ago(e.optLong("t"))) } }
        "Asks" -> { val l = remember(v) { Being.asks(c).all().sortedByDescending { it.optLong("t") } }
            if (l.isEmpty()) Text("It hasn't asked for anything yet. Whenever it wants to remove something, delete files on its PC or act outside the phone, it asks here and by notification.", color = BP.dim)
            l.forEach { a -> Card {
                Text(a.optString("what"), color = BP.text, fontWeight = FontWeight.SemiBold); Text("Why: ${a.optString("why")}", color = BP.dim, fontSize = 12.sp); Text("How: ${a.optString("how")}", color = BP.dim, fontSize = 12.sp)
                if (a.optString("state") == "open") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Approve", true) { Being.answer(c, a.optString("id"), true); Being.version++ }; Pill("Deny", false) { Being.answer(c, a.optString("id"), false); Being.version++ } }
                else Text(a.optString("state").replaceFirstChar { it.uppercase() }, color = BP.warm, fontSize = 12.sp) } } }
        else -> Settings(onOpen)
    }
}

/** One moment in the conversation: something said, or something it did. */
internal data class LifeItem(val key: String, val t: Long, val kind: String, val text: String, val me: Boolean = false, val emotion: String = "normal",
                             val work: JSONObject? = null, val ask: JSONObject? = null, val error: Boolean = false)

private val LIFE_LABEL = mapOf("found" to "🔭 Found something", "made" to "🎨 Made something", "thought" to "📝 Diary", "proud" to "🎉 Proud of this",
    "scar" to "🤕 Didn't go well", "sleep" to "💤 Went to sleep", "wake" to "☀ Woke up", "home" to "🪴 Its room", "gift" to "🎁 Made you a gift",
    "project" to "🗂 Project", "learned" to "📚 Learned", "grew" to "✨ Grew up", "missed" to "🪟 Missed you", "born" to "🥚 Born", "hello" to "👋 Noticed you",
    "predict" to "🔮 Bets about the week", "news" to "📰 Read the news", "dream" to "🌙 Dreamt", "ask" to "✋ Asks you", "thanks" to "🙏", "ok" to "👌")

/** Its whole life as one timeline: your chat with it, its diary, its dreams and what it asks you, oldest first. */
internal fun lifeline(c: android.content.Context): List<LifeItem> {
    val art = World.works(c).all().filter { it.optString("kind") == "art" }
    val chat = Being.chat(c).all().map { m -> LifeItem("c" + m.optString("id") + m.optLong("t"), m.optLong("t"), "talk", m.optString("text"), m.optBoolean("me"), m.optString("emotion"), error = m.optBoolean("error")) }
    val life = Being.journal(c).all().filter { it.optString("kind") != "ask" }.map { e ->
        val t = e.optLong("t")
        LifeItem("j" + e.optString("id") + t, t, e.optString("kind"), e.optString("text"),
            work = if (e.optString("kind") == "made") art.firstOrNull { kotlin.math.abs(it.optLong("t") - t) < 15_000 } else null)
    }
    val dreams = Being.dreams(c).all().map { d -> LifeItem("d" + d.optString("id") + d.optLong("t"), d.optLong("t"), "dream", d.optString("text")) }
    val asks = Being.asks(c).all().filter { it.optString("state") == "open" }.map { a -> LifeItem("a" + a.optString("id"), a.optLong("t"), "ask", a.optString("what"), ask = a) }
    return (chat + life + dreams + asks).sortedBy { it.t }.distinctBy { it.key }.takeLast(150)
}

@Composable
private fun LifeRow(e: LifeItem, look: Look, onOpen: (String) -> Unit) {
    val c = LocalContext.current
    if (e.kind == "talk") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (e.me) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
            if (!e.me) { Box(Modifier.size(26.dp, 34.dp)) { Robot(look, Pose.IDLE, if (e.error) Face.SAD else Face.NORMAL, Modifier.fillMaxSize()) }; Spacer(Modifier.width(6.dp)) }
            Text(e.text, Modifier.widthIn(max = 290.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (e.me) 18.dp else 4.dp, bottomEnd = if (e.me) 4.dp else 18.dp))
                .background(if (e.me) BP.glow else if (e.error) BP.warm.copy(alpha = 0.14f) else BP.bubble)
                .clickable(enabled = !e.me && !e.error) { BeingVoice.speak(c, e.text, e.emotion) }
                .padding(horizontal = 13.dp, vertical = 9.dp), color = if (e.me) BP.onGlow else BP.text, fontSize = 15.sp, lineHeight = 20.sp)
        }
        return
    }
    // something it did: a small note from its life, not a chat bubble
    Column(Modifier.fillMaxWidth().padding(start = 32.dp, end = 24.dp)) {
        Text((LIFE_LABEL[e.kind] ?: e.kind) + "  ·  " + ago(e.t), color = BP.dim, fontSize = 11.sp)
        Spacer(Modifier.height(3.dp))
        Column(Modifier.fillMaxWidth().clip(com.nizam.app.ui.design.labShape(14.dp)).border(1.dp, BP.line, com.nizam.app.ui.design.labShape(14.dp)).background(BP.panel).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            e.work?.let { w -> Box(Modifier.size(120.dp).clip(com.nizam.app.ui.design.labShape(8.dp))) { PixelArt(w, Modifier.fillMaxSize()) } }
            Text(e.text, color = BP.text, fontSize = 14.sp, lineHeight = 19.sp, fontFamily = if (e.kind == "dream") FontFamily.Serif else null)
            e.ask?.let { a ->
                if (a.optString("why").isNotBlank()) Text("Why: ${a.optString("why")}", color = BP.dim, fontSize = 12.sp)
                if (a.optString("how").isNotBlank()) Text("How: ${a.optString("how")}", color = BP.dim, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Approve", true) { Being.answer(c, a.optString("id"), true); Being.version++ }
                    Pill("Deny", false) { Being.answer(c, a.optString("id"), false); Being.version++ }
                }
            }
        }
    }
}

@Composable
private fun WorkCard(w: JSONObject, onOpen: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Card(onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Small((KIND_LABEL[w.optString("kind")] ?: w.optString("kind")) + " · " + ago(w.optLong("t")) + (w.optString("tool_title").takeIf { it.isNotBlank() }?.let { " · with $it" } ?: ""))
                Text(w.optString("title"), color = BP.text, fontWeight = FontWeight.SemiBold) }
            if (w.optString("kind") == "art") Box(Modifier.size(64.dp).clip(com.nizam.app.ui.design.labShape(6.dp))) { PixelArt(w, Modifier.fillMaxSize()) }
        }
        if (w.optString("kind") == "art" && open) Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) { PixelArt(w, Modifier.size(256.dp)) }
        val body = w.optString("body")
        if (body.isNotBlank()) Text(if (open) body else body.take(160) + if (body.length > 160) "…" else "", color = BP.text.copy(alpha = 0.9f), fontSize = 13.sp,
            fontFamily = if (w.optString("kind") == "pc") BP.mono else null)
        if (open) {
            if (w.optString("why").isNotBlank()) Text("Why: ${w.optString("why")}", color = BP.warm, fontSize = 12.sp)
            if (w.optString("url").isNotBlank()) Text(w.optString("url"), color = BP.glow, fontSize = 12.sp)
            if (w.optString("route").isNotBlank()) Text("Open ${w.optString("tool_title")} ›", Modifier.clickable { onOpen(w.optString("route")) }, color = BP.glow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Settings(onOpen: (String) -> Unit) {
    val c = LocalContext.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Its voice", Modifier.weight(1f), color = BP.text); var on by remember { mutableStateOf(Being.voiceOn(c)) }; Switch(on, { on = it; Being.setVoice(c, it); if (!it) BeingVoice.stop() }) }
        Text("Which voice (the best ones on your phone first; tap to hear it)", color = BP.dim, fontSize = 12.sp)
        var voices by remember { mutableStateOf(BeingVoice.voices(c)) }
        LaunchedEffect(Unit) { com.nizam.app.ui.design.guard { BeingVoice.ensure(c); repeat(10) { if (voices.isEmpty()) { delay(500); voices = BeingVoice.voices(c) } } } }
        var chosen by remember { mutableStateOf(Being.voiceName(c)) }
        if (voices.isEmpty()) Text("Loading voices… For a much more natural voice, install Speech Services by Google and its high-quality English voices.", color = BP.dim, fontSize = 12.sp)
        voices.take(12).forEach { vo -> Row(Modifier.fillMaxWidth().clickable { chosen = vo.name; BeingVoice.use(c, vo.name); BeingVoice.preview(c, vo.name) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (chosen == vo.name) "●" else "○", color = BP.glow, modifier = Modifier.width(22.dp))
            Text("${vo.locale.displayCountry.ifBlank { vo.locale.displayLanguage }} · ${vo.name.substringAfterLast('-').take(14)}", Modifier.weight(1f), color = BP.text, fontSize = 13.sp)
            Small(when { vo.quality >= 500 -> "natural"; vo.quality >= 400 -> "good"; else -> "basic" } + if (vo.isNetworkConnectionRequired) " · online" else "")
        } }
    }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("It walks around Atlas's screens", Modifier.weight(1f), color = BP.text, fontSize = 13.sp)
            var on by remember { mutableStateOf(Being.roams(c)) }; Switch(on, { on = it; Being.setRoams(c, it) }) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { var lv by remember { mutableStateOf(Being.roamLevel(c)) }
            listOf("Sometimes", "Often", "Always around").forEachIndexed { i, n -> Pill(n, lv == i) { lv = i; Being.setRoamLevel(c, i) } } }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("It comments on the screen you're on (it only knows the screen's name)", Modifier.weight(1f), color = BP.text, fontSize = 13.sp)
            var on by remember { mutableStateOf(Being.comments(c)) }; Switch(on, { on = it; Being.setComments(c, it) }) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("It can message you (max 3 a day, never at night)", Modifier.weight(1f), color = BP.text, fontSize = 13.sp)
            var on by remember { mutableStateOf(Being.messagesOn(c)) }; Switch(on, { on = it; Being.setMessages(c, it) }) }
    }
    Card {
        Text("Its own computer", color = BP.glow, fontWeight = FontWeight.SemiBold)
        Text("Give it one of Atlas's PCs and it lives on it: writes programs, runs experiments, downloads things, in its own folder. Anything that deletes files waits for your OK. Make a separate PC just for it so it never touches yours.", color = BP.dim, fontSize = 12.sp)
        val pcs = remember { runCatching { com.nizam.app.feature.pc.PcEnv.all(c).filter { it.optBoolean("ready") } }.getOrDefault(emptyList()) }
        var pc by remember { mutableStateOf(World.pcId(c)) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("None", pc == null) { pc = null; World.setPc(c, null) }
            pcs.forEach { o -> Pill(o.optString("name"), pc == o.optString("id")) { pc = o.optString("id"); World.setPc(c, o.optString("id")); Being.write(c, "home", "I've got my own computer now. ${o.optString("name")}. Mine.") } }
        }
        Text("Set up a new PC ›", Modifier.clickable { onOpen("nx/pc") }, color = BP.glow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    Card {
        Text("Thinking budget a day (each thought, exploration, tool use or dream uses your AI key once)", color = BP.dim, fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { var b by remember { mutableStateOf(Being.budget(c)) }
            listOf(8, 16, 24, 48, 96, 200).forEach { n -> Pill("$n", b == n) { b = n; Being.setBudget(c, n) } } }
        Text(if (BeingFreedom.data(c)) "What it can use: the whole internet, every AI tool in Atlas, Tool Forge, its own PC, and (because you allowed it on the Freedom screen) your Atlas data and tools. You choose how far that goes there." else "What it can use: the whole internet, every AI tool in Atlas (for its own projects), Tool Forge to build gifts, its own PC. What it can't: your data, files, messages, contacts, photos, or anything on your phone.", color = BP.dim, fontSize = 12.sp)
    }
}

val BeingSpecs: List<com.nizam.app.feature.nx.Spec> get() = listOf(
    com.nizam.app.feature.nx.ScreenSpec("being", "Your Atlas being", "A little robot living inside Atlas with its own name, voice, room, skills, projects, computer and free will",
        androidx.compose.material.icons.Icons.Outlined.Pets, com.nizam.app.ui.design.Hub.Memory,
        "being creature alive living pet robot bot organism life free will autonomous companion home dreams diary") { container, open -> BeingScreen(container, open) })
