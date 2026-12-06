package com.nizam.app.feature.reach

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nizam.app.AppContainer
import com.nizam.app.feature.nx.ScreenSpec
import com.nizam.app.feature.nx.Spec
import com.nizam.app.ui.components.Feedback
import com.nizam.app.ui.design.AtlasScreen
import com.nizam.app.ui.design.Button
import com.nizam.app.ui.design.Hub
import com.nizam.app.ui.design.ListRow
import com.nizam.app.ui.design.OutlinedButton
import com.nizam.app.ui.design.OutlinedTextField
import com.nizam.app.ui.design.SectionHeader
import com.nizam.app.ui.design.Space
import com.nizam.app.ui.design.rememberSafeScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

val ReachSpecs: List<Spec> get() = listOf(
    ScreenSpec("reach", "Atlas Reach", "Atlas beyond its own screens: Telegram, your chats, phone calls, logins and limits, and how it grows", Icons.Outlined.Hub, Hub.Tools,
        "reach agent telegram whatsapp group calls twilio keyring limits curator soul loose ends judgment") { _, open -> ReachHub(open) },
    ScreenSpec("reachline", "Atlas line (Telegram)", "Message Atlas from Telegram like a person; approve things with a tap", Icons.Outlined.Send, Hub.Tools,
        "telegram bot line message atlas remote chat approve") { _, _ -> LineScreen() },
    ScreenSpec("reachgroups", "Atlas in your chats", "Atlas answers in WhatsApp groups you choose, and in your own chats", Icons.Outlined.Groups, Hub.Social,
        "group chat whatsapp atlas lists splits plans mention") { _, _ -> GroupsScreen() },
    ScreenSpec("reachcalls", "Atlas calls for you", "Atlas phones someone, delivers your message, asks your question and reports back", Icons.Outlined.Phone, Hub.Tools,
        "call phone twilio voice ask answer tailor shop agent") { _, _ -> CallsScreen() },
    ScreenSpec("reachkeys", "Logins & spending limits", "Saved logins the app agent can sign in with, and how much it may spend", Icons.Outlined.VpnKey, Hub.Money,
        "keyring login password vault mandate limit spend budget agent pay order") { _, _ -> KeysScreen() },
    ScreenSpec("reachcurator", "Skill curator", "Atlas reviews, fixes, merges and archives its own skills every week", Icons.Outlined.AutoFixHigh, Hub.Tools,
        "skills curator archive restore pin improve self learning") { ct, _ -> CuratorScreen(ct) },
    ScreenSpec("reachsoul", "Atlas's living soul", "Who Atlas is, in five parts — versioned, and Atlas proposes its own changes", Icons.Outlined.Face, Hub.Tools,
        "soul identity values voice will lines persona reflect versions") { ct, _ -> SoulPlusScreen(ct) },
    ScreenSpec("reachends", "Loose ends", "Who owes you a reply, and subscriptions you pay for but don't use", Icons.Outlined.HourglassEmpty, Hub.Home,
        "loose ends follow up waiting reply subscriptions cancel unused") { ct, _ -> EndsScreen(ct) },
    ScreenSpec("reachjudgment", "Your judgment", "Atlas learns what you always approve, and can decide those for you", Icons.Outlined.Gavel, Hub.Tools,
        "judgment approvals twin decide auto approve rules") { _, _ -> JudgmentScreen() },
)

@Composable
private fun Card(content: @Composable () -> Unit) {
    val m = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = Space.page, vertical = Space.xs).fillMaxWidth().clip(com.nizam.app.ui.design.labShape(16.dp))
        .background(m.surfaceVariant.copy(alpha = 0.55f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun Toggle(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onChange)
    }
}

@Composable
private fun Muted(text: String) = Text(text, Modifier.padding(horizontal = Space.page, vertical = 4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun ago(t: Long): String = if (t <= 0) "never" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t))

// ── hub ─────────────────────────────────────────────────────────────────────────────────────────
@Composable
fun ReachHub(open: (String) -> Unit) {
    val c = LocalContext.current
    AtlasScreen(title = "Atlas Reach", subtitle = "Atlas acting in the world — on Telegram, in your chats, on calls and in your apps", hub = Hub.Tools) {
        item("status") {
            Card {
                Text("Telegram line: " + when { Reach.telegramToken(c).isBlank() -> "no bot token yet"; !Line.paired(c) -> "not paired"; Line.on(c) -> "open"; else -> "paired, off" }, fontSize = 13.sp)
                Text("Group Atlas: " + if (GroupAtlas.on(c)) "${GroupAtlas.groups(c).size} groups" else "off", fontSize = 13.sp)
                Text("Calls: " + if (Calls.ready(c)) "ready" else "add your Twilio key", fontSize = 13.sp)
                Text("Waiting on replies: ${LooseEnds.waiting(c).size} · Approvals waiting: ${runCatching { com.nizam.app.feature.agent.ApprovalInbox.pending(c).size }.getOrDefault(0)}", fontSize = 13.sp)
            }
        }
        ReachSpecs.drop(1).forEach { s -> item(s.id) { ListRow(s.title, supporting = s.blurb, icon = s.icon) { open("nx/" + s.id) } } }
        item("agent") { ListRow("The app agent", supporting = "Say what you want; Atlas operates your other apps (uses your logins and limits)", icon = Icons.Outlined.AutoFixHigh) { open("power/agent") } }
    }
}

// ── Telegram line ───────────────────────────────────────────────────────────────────────────────
@Composable
fun LineScreen() {
    val c = LocalContext.current
    var on by remember { mutableStateOf(Line.on(c)) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(on) { while (true) { delay(3000); tick++ } }
    val token = Reach.telegramToken(c)
    AtlasScreen(title = "Atlas line", subtitle = "Talk to Atlas from Telegram, wherever you are") {
        item("how") {
            Card {
                Text("1. In Telegram, message @BotFather → /newbot → copy the token.", fontSize = 13.sp)
                Text("2. Put it in Settings › API keys › Telegram bot (or the ATLAS_KEY_TELEGRAM secret so every build has it).", fontSize = 13.sp)
                Text("3. Turn the line on below, then send your bot the pairing message shown here.", fontSize = 13.sp)
                Text("Only your paired Telegram account can talk to it. Everyone else is ignored.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item("tok") { Muted(if (token.isBlank()) "No bot token yet." else "Bot token set (" + com.nizam.app.net.ApiKeys.mask(token) + ")") }
        item("on") { Toggle("Line open", "Keeps a quiet notification while open, so Android doesn't close it", on) { on = it; Line.setOn(c, it) } }
        item("pair") {
            Card {
                if (Line.paired(c)) {
                    Text("Paired with ${Line.pairedName(c).ifBlank { "your Telegram" }}", fontWeight = FontWeight.SemiBold)
                    Text("Last checked: " + ago(Line.lastSeen(c) + tick * 0), fontSize = 12.sp)
                    TextButton({ Line.unpair(c); tick++ }) { Text("Unpair") }
                } else {
                    Text("Send this to your bot:", fontSize = 13.sp)
                    Text("/start ${Line.code(c)}", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                }
            }
        }
        item("tips") { Muted("Try: “what's on today?”, “/do order my usual from foodpanda”, “/call tailor | | is my suit ready?”, “/pending”, “/ends”. Atlas also sends you its alerts and finished work here.") }
        item("logh") { SectionHeader("Recent") }
        Line.log(c).reversed().take(30).forEachIndexed { i, o ->
            item("l$i-$tick") { Card { Text(o.optString("who"), fontWeight = FontWeight.SemiBold, fontSize = 12.sp); Text(o.optString("text"), fontSize = 13.sp, maxLines = 6) } }
        }
    }
}

// ── groups & own chats ──────────────────────────────────────────────────────────────────────────
@Composable
fun GroupsScreen() {
    val c = LocalContext.current
    var on by remember { mutableStateOf(GroupAtlas.on(c)) }
    var groups by remember { mutableStateOf(GroupAtlas.groups(c)) }
    var mine by remember { mutableStateOf(GroupAtlas.mine(c)) }
    var add by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    val pending = remember(tick) { GroupAtlas.pending(c).all() }
    AtlasScreen(title = "Atlas in your chats", subtitle = "People write “Atlas, …” and it answers in the chat", hub = Hub.Social) {
        item("on") { Toggle("Answer in chats", "Needs Atlas's notification access. Replies start with 🤖 Atlas so nobody is misled.", on) { on = it; GroupAtlas.setOn(c, it) } }
        item("na") { TextButton({ runCatching { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, Modifier.padding(horizontal = Space.page)) { Text("Notification access settings") } }
        if (pending.isNotEmpty()) {
            item("ph") { SectionHeader("Waiting for your OK") }
            pending.forEach { o -> item("p" + o.optString("id")) { Card {
                Text("${o.optString("group")} — ${o.optString("who")}: ${o.optString("ask")}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Atlas needs: " + o.optString("question"), fontSize = 13.sp)
                Text("Would send: " + o.optString("draft"), fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ Feedback.show(GroupAtlas.release(c, o.optString("id"), true)); tick++ }) { Text("Send it") }
                    OutlinedButton({ Feedback.show(GroupAtlas.release(c, o.optString("id"), false)); tick++ }) { Text("Don't") }
                }
            } } }
        }
        item("addh") { SectionHeader("Add a chat") }
        item("add") {
            Column(Modifier.padding(horizontal = Space.page)) {
                OutlinedTextField(add, { add = it }, Modifier.fillMaxWidth(), placeholder = { Text("Chat name exactly as it shows") }, singleLine = true)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ if (add.isNotBlank()) { groups = (groups + add.trim()).distinct(); GroupAtlas.setGroups(c, groups); add = "" } }) { Text("As a group") }
                    OutlinedButton({ if (add.isNotBlank()) { mine = (mine + add.trim()).distinct(); GroupAtlas.setMine(c, mine); add = "" } }) { Text("As my own chat") }
                }
                Text("Groups get a walled-off Atlas that only knows that group. “My own chat” (e.g. your second number) gets your full personal Atlas.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val recent = GroupAtlas.recentChats().filter { s -> s.title !in groups && s.title !in mine }.take(8)
        if (recent.isNotEmpty()) item("rec") { Muted("Seen recently: " + recent.joinToString { it.title + if (it.group) " (group)" else "" }) }
        item("gh") { SectionHeader("Groups") }
        if (groups.isEmpty()) item("ge") { Muted("None yet.") }
        groups.forEach { g -> item("g$g") {
            val notes = GroupAtlas.notesFor(c, g)
            Card {
                Text(g, fontWeight = FontWeight.SemiBold)
                if (notes.isEmpty()) Text("No notes yet.", fontSize = 12.sp) else notes.takeLast(12).forEach { Text("• " + it.optString("text"), fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ groups = groups - g; GroupAtlas.setGroups(c, groups) }) { Text("Remove") }
                    TextButton({ GroupAtlas.clearNotes(c, g); tick++ }) { Text("Clear notes") }
                }
            }
        } }
        item("mh") { SectionHeader("My own chats") }
        if (mine.isEmpty()) item("me") { Muted("None yet.") }
        mine.forEach { g -> item("m$g") { ListRow(g, supporting = "Full Atlas — start a message with “Atlas,”", trailing = { TextButton({ mine = mine - g; GroupAtlas.setMine(c, mine) }) { Text("Remove") } }) } }
    }
}

// ── calls ───────────────────────────────────────────────────────────────────────────────────────
@Composable
fun CallsScreen() {
    val c = LocalContext.current
    var who by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    var intro by remember { mutableStateOf(Reach.p(c).getString("call_intro", "Hello, this is an automated assistant calling on behalf of my owner.").orEmpty()) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(4000); tick++ } }
    val calls = remember(tick) { Calls.all(c) }
    AtlasScreen(title = "Atlas calls for you", subtitle = "It speaks your message, asks your question, and tells you the answer") {
        if (!Calls.ready(c)) item("setup") { Card {
            Text("Set up once", fontWeight = FontWeight.SemiBold)
            Text("Make a Twilio account, buy a number, then in Settings › API keys add “Twilio” as AccountSID:AuthToken and “Twilio number” as +1… (or the ATLAS_KEY_TWILIO and ATLAS_KEY_TWILIO_FROM secrets). Calls to Pakistan are charged by Twilio per minute.", fontSize = 13.sp)
        } }
        item("form") {
            Column(Modifier.padding(horizontal = Space.page), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(who, { who = it }, Modifier.fillMaxWidth(), placeholder = { Text("Who — a contact name or number") }, singleLine = true)
                OutlinedTextField(msg, { msg = it }, Modifier.fillMaxWidth(), placeholder = { Text("What to tell them (optional)") }, minLines = 2)
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("What to ask them (they answer after a beep)") }, minLines = 2)
                Button({ Feedback.show(Calls.place(c, who, msg, q)); tick++ }, enabled = who.isNotBlank() && (msg.isNotBlank() || q.isNotBlank())) { Text("Call now") }
                Text("Atlas only calls when you press this, or when you ask it to and approve.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item("intro") {
            Column(Modifier.padding(horizontal = Space.page, vertical = 8.dp)) {
                OutlinedTextField(intro, { intro = it; Reach.p(c).edit().putString("call_intro", it).apply() }, Modifier.fillMaxWidth(), label = { Text("How Atlas introduces itself") })
            }
        }
        item("h") { SectionHeader("Calls") }
        if (calls.isEmpty()) item("e") { Muted("No calls yet.") }
        calls.take(30).forEach { o -> item("c" + o.optString("id") + tick) { Card {
            Text("${o.optString("who")} · ${o.optString("state")}", fontWeight = FontWeight.SemiBold)
            if (o.optString("question").isNotBlank()) Text("Asked: " + o.optString("question"), fontSize = 13.sp)
            if (o.optString("result").isNotBlank()) Text(o.optString("result"), fontSize = 13.sp)
            Text(ago(o.optLong("t")), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } } }
    }
}

// ── keyring & limits ────────────────────────────────────────────────────────────────────────────
@Composable
fun KeysScreen() {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var app by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var mApp by remember { mutableStateOf("") }
    var per by remember { mutableStateOf("") }
    var month by remember { mutableStateOf("") }
    val keys = remember(tick) { Keyring.all(c) }
    val limits = remember(tick) { Mandates.all(c) }
    AtlasScreen(title = "Logins & spending limits", subtitle = "What the app agent may sign in to, and how much it may spend", hub = Hub.Money) {
        item("kh") { SectionHeader("Saved logins") }
        item("kn") { Muted("Sealed with your phone's secure hardware key. Never shown again, never sent to the AI, and Atlas asks before each sign-in. Banking and wallet apps stay off-limits.") }
        keys.forEach { k -> item("k" + k.optString("id")) { ListRow(k.optString("app"), supporting = k.optString("user") + " · ••••••",
            trailing = { TextButton({ Keyring.remove(c, k.optString("id")); tick++ }) { Text("Remove") } }) } }
        item("kadd") {
            Column(Modifier.padding(horizontal = Space.page), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(app, { app = it }, Modifier.fillMaxWidth(), placeholder = { Text("App (e.g. Daraz, Careem, foodpanda)") }, singleLine = true)
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), placeholder = { Text("Email, phone or username") }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), placeholder = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button({ Keyring.add(c, app, user, pass); app = ""; user = ""; pass = ""; tick++; Feedback.show("Saved and sealed") }, enabled = app.isNotBlank() && user.isNotBlank() && pass.isNotBlank()) { Text("Save login") }
            }
        }
        item("mh") { SectionHeader("Spending limits") }
        item("mn") { Muted("When the app agent reaches a pay or order button, it reads the total and checks it here. Over a limit it stops. “Go ahead inside the limit” lets it finish without asking.") }
        limits.forEach { m -> item("m" + m.optString("id")) { Card {
            val spent = Mandates.spentThisMonth(c, m.optString("app"))
            Text(m.optString("app"), fontWeight = FontWeight.SemiBold)
            Text("Rs ${m.optDouble("perOrder").toLong()} per order · Rs ${m.optDouble("perMonth").toLong()} a month · Rs ${spent.toLong()} spent this month", fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Go ahead inside the limit", Modifier.weight(1f), fontSize = 13.sp)
                Switch(m.optBoolean("auto"), { Mandates.setAuto(c, m.optString("id"), it); tick++ })
            }
            TextButton({ Mandates.remove(c, m.optString("id")); tick++ }) { Text("Remove") }
        } } }
        item("madd") {
            Column(Modifier.padding(horizontal = Space.page), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(mApp, { mApp = it }, Modifier.fillMaxWidth(), placeholder = { Text("App (e.g. foodpanda)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(per, { per = it.filter { ch -> ch.isDigit() } }, Modifier.weight(1f), placeholder = { Text("Per order Rs") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(month, { month = it.filter { ch -> ch.isDigit() } }, Modifier.weight(1f), placeholder = { Text("Per month Rs") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Button({ Mandates.add(c, mApp, per.toDoubleOrNull() ?: 0.0, month.toDoubleOrNull() ?: 0.0, false); mApp = ""; per = ""; month = ""; tick++ }, enabled = mApp.isNotBlank() && (per.isNotBlank() || month.isNotBlank())) { Text("Add limit") }
            }
        }
        val log = Mandates.spend(c).all().sortedByDescending { it.optLong("t") }.take(15)
        if (log.isNotEmpty()) { item("sh") { SectionHeader("What the agent spent") }
            log.forEach { s -> item("s" + s.optString("id")) { ListRow("Rs ${s.optDouble("amount").toLong()} · ${s.optString("app")}", supporting = s.optString("what") + " · " + ago(s.optLong("t"))) } } }
    }
}

// ── curator ─────────────────────────────────────────────────────────────────────────────────────
@Composable
fun CuratorScreen(container: AppContainer) {
    val c = LocalContext.current
    val scope = rememberSafeScope()
    var on by remember { mutableStateOf(SkillCurator.on(c)) }
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    val skills = remember(tick) { com.nizam.app.feature.agent.SkillsPro.all(c) }
    val archived = remember(tick) { SkillCurator.archive(c).all().sortedByDescending { it.optLong("t") } }
    val reports = remember(tick) { SkillCurator.reports(c).all().sortedByDescending { it.optLong("t") }.take(5) }
    AtlasScreen(title = "Skill curator", subtitle = "Atlas keeps its own skills sharp. It never deletes — archived skills come back with a tap.") {
        item("on") { Toggle("Weekly review", "Last run: " + ago(SkillCurator.lastRun(c)), on) { on = it; SkillCurator.setOn(c, it) } }
        item("run") { Button({ busy = true; scope.launch { val r = withContext(Dispatchers.IO) { runCatching { SkillCurator.run(c, container) }.getOrElse { "Couldn't run: " + Feedback.friendly(it) } }; busy = false; tick++; Feedback.show(r.lines().first()) } },
            Modifier.padding(horizontal = Space.page), enabled = !busy) { Text(if (busy) "Reviewing…" else "Review now") } }
        if (reports.isNotEmpty()) { item("rh") { SectionHeader("Last reviews") }
            reports.forEach { r -> item("r" + r.optString("id")) { Card { Text(ago(r.optLong("t")), fontSize = 11.sp); Text(r.optString("text"), fontSize = 13.sp) } } } }
        item("sh") { SectionHeader("Skills (${skills.size}) — pin the ones that are yours") }
        skills.forEach { s -> item("s" + s.optString("id") + tick) { ListRow(s.optString("name"),
            supporting = "${s.optInt("okRuns")} worked · ${s.optInt("failRuns")} failed" + (s.optString("curated").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            trailing = { Switch(SkillCurator.pinned(s), { SkillCurator.setPinned(c, s.optString("id"), it); tick++ }) }) } }
        item("ah") { SectionHeader("Archive (${archived.size})") }
        archived.forEach { a -> item("a" + a.optString("id")) { ListRow(a.optString("name"), supporting = a.optString("why") + " · " + ago(a.optLong("t")),
            trailing = { if (a.optString("kind") == "skill") TextButton({ Feedback.show(SkillCurator.restore(c, a.optString("id"))); tick++ }) { Text("Restore") } }) } }
    }
}

// ── soul ────────────────────────────────────────────────────────────────────────────────────────
@Composable
fun SoulPlusScreen(container: AppContainer) {
    val c = LocalContext.current
    val scope = rememberSafeScope()
    var tick by remember { mutableIntStateOf(0) }
    val parts = remember(tick) { SoulPlus.PARTS.associate { it.first to mutableStateOf(SoulPlus.part(c, it.first)) } }
    var reflect by remember { mutableStateOf(SoulPlus.reflectOn(c)) }
    var busy by remember { mutableStateOf(false) }
    val proposals = remember(tick) { SoulPlus.proposals(c).all() }
    val versions = remember(tick) { SoulPlus.versions(c).all().sortedByDescending { it.optLong("t") }.take(12) }
    AtlasScreen(title = "Atlas's living soul", subtitle = "Read before every answer. Every change is kept, so you can go back.") {
        if (proposals.isNotEmpty()) {
            item("ph") { SectionHeader("Atlas proposes") }
            proposals.forEach { o -> item("p" + o.optString("id")) { Card {
                Text(SoulPlus.PARTS.firstOrNull { it.first == o.optString("part") }?.second.orEmpty(), fontWeight = FontWeight.SemiBold)
                Text(o.optString("text"), fontSize = 13.sp)
                Text("Why: " + o.optString("why"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ SoulPlus.accept(c, o.optString("id")); tick++ }) { Text("Accept") }
                    OutlinedButton({ SoulPlus.reject(c, o.optString("id")); tick++ }) { Text("No") }
                }
            } } }
        }
        SoulPlus.PARTS.forEach { (k, label) -> item("f$k$tick") {
            Column(Modifier.padding(horizontal = Space.page, vertical = 4.dp)) {
                val st = parts[k]!!
                OutlinedTextField(st.value, { st.value = it }, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = 2)
            }
        } }
        item("save") { Row(Modifier.padding(horizontal = Space.page, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ SoulPlus.save(c, parts.mapValues { it.value.value }, "Edited by you"); tick++; Feedback.show("Soul saved") }) { Text("Save") }
            OutlinedButton({ busy = true; scope.launch { val r = withContext(Dispatchers.IO) { runCatching { SoulPlus.reflect(c, container) }.getOrElse { Feedback.friendly(it) } }; busy = false; tick++; Feedback.show(r) } }, enabled = !busy) { Text(if (busy) "Reflecting…" else "Let Atlas reflect now") }
        } }
        item("ref") { Toggle("Weekly reflection", "Atlas proposes changes to itself; nothing changes until you accept", reflect) { reflect = it; SoulPlus.setReflect(c, it) } }
        item("vh") { SectionHeader("Versions") }
        if (versions.isEmpty()) item("ve") { Muted("No earlier versions yet.") }
        versions.forEach { v -> item("v" + v.optString("id")) { ListRow(ago(v.optLong("t")), supporting = v.optString("why"),
            trailing = { TextButton({ Feedback.show(SoulPlus.restore(c, v.optString("id"))); tick++ }) { Text("Go back") } }) } }
    }
}

// ── loose ends ──────────────────────────────────────────────────────────────────────────────────
@Composable
fun EndsScreen(container: AppContainer) {
    val c = LocalContext.current
    val scope = rememberSafeScope()
    var on by remember { mutableStateOf(LooseEnds.on(c)) }
    var tick by remember { mutableIntStateOf(0) }
    var subs by remember { mutableStateOf<List<LooseEnds.Sub>?>(null) }
    val waits = remember(tick) { LooseEnds.waiting(c) }
    LaunchedEffect(tick) { subs = withContext(Dispatchers.IO) { runCatching { LooseEnds.subscriptions(c) }.getOrDefault(emptyList()) } }
    AtlasScreen(title = "Loose ends", subtitle = "Nothing quietly goes cold", hub = Hub.Home) {
        item("on") { Toggle("Watch for loose ends", "Follow-ups come between 10am and 9pm only", on) { on = it; LooseEnds.setOn(c, it) } }
        item("wh") { SectionHeader("Waiting on a reply (${waits.size})") }
        if (waits.isEmpty()) item("we") { Muted("When you ask someone a question in a chat and they go quiet for a day, it shows up here.") }
        waits.forEach { w -> item("w" + w.optString("id")) { Card {
            Text(w.optString("chat"), fontWeight = FontWeight.SemiBold)
            Text("“" + w.optString("question") + "” · " + ago(w.optLong("t")), fontSize = 13.sp)
            if (w.optString("draft").isNotBlank()) Text("Follow-up: " + w.optString("draft"), fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (w.optString("draft").isNotBlank()) Button({ Feedback.show(LooseEnds.sendFollowUp(c, w.optString("id"))); tick++ }) { Text("Send follow-up") }
                TextButton({ LooseEnds.dismiss(c, w.optString("id")); tick++ }) { Text("Dismiss") }
            }
        } } }
        item("sh") { SectionHeader("Subscriptions") }
        val list = subs
        when {
            list == null -> item("sl") { Muted("Reading your bank messages…") }
            list.isEmpty() -> item("se") { Muted("No repeating charges found. This reads bank SMS (allow SMS access in Money › Bank SMS) and app usage (Settings › Usage access).") }
            else -> {
                item("st") { Muted("About Rs ${list.sumOf { it.monthly }.toLong()} a month · Rs ${(list.sumOf { it.monthly } * 12).toLong()} a year") }
                list.forEach { s -> item("s" + s.name) { Card {
                    Text(s.name + " · Rs ${s.monthly.toLong()}/month", fontWeight = FontWeight.SemiBold)
                    Text("${s.charges} charges · last ${s.lastDate}" + (s.lastOpenedDays?.let { " · opened $it days ago" } ?: ""), fontSize = 13.sp)
                    if ((s.lastOpenedDays ?: 0) > 30) Text("You're paying for this but not using it.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    TextButton({ com.nizam.app.feature.future.AppAgent.start(c, container, "cancel my ${s.name} subscription") }) { Text("Cancel it with the app agent") }
                } } }
            }
        }
        item("ua") { TextButton({ runCatching { c.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, Modifier.padding(horizontal = Space.page)) { Text("Usage access settings") } }
        item("sp") { Spacer(Modifier.padding(bottom = 40.dp)) }
    }
}

// ── judgment ────────────────────────────────────────────────────────────────────────────────────
@Composable
fun JudgmentScreen() {
    val c = LocalContext.current
    var on by remember { mutableStateOf(Judgment.on(c)) }
    var tick by remember { mutableIntStateOf(0) }
    val rules = remember(tick) { Judgment.rules(c).all().sortedByDescending { it.optInt("yes") } }
    AtlasScreen(title = "Your judgment", subtitle = "What you always approve, Atlas can decide — only where you say so") {
        item("on") { Toggle("Use my judgment", "High-risk requests always wait for you. One “no” and that rule goes back to asking.", on) { on = it; Judgment.setOn(c, it) } }
        if (rules.isEmpty()) item("e") { Muted("Approve or decline a few things in the approval inbox and the patterns appear here.") }
        rules.forEach { r -> item("r" + r.optString("id") + tick) { Card {
            Text(r.optString("action").replace('_', ' ') + " · from " + r.optString("source"), fontWeight = FontWeight.SemiBold)
            Text("You approved ${r.optInt("yes")} · declined ${r.optInt("no")}", fontSize = 13.sp)
            if (r.optString("example").isNotBlank()) Text("e.g. " + r.optString("example"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (Judgment.ready(r)) "Let Atlas decide these" else "Needs 3 approvals and no declines", Modifier.weight(1f), fontSize = 13.sp)
                Switch(r.optBoolean("auto"), { Judgment.setAuto(c, r.optString("id"), it); tick++ }, enabled = Judgment.ready(r))
            }
        } } }
    }
}

@Suppress("unused") private fun openUrl(c: android.content.Context, u: String) = runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
@Suppress("unused") private fun j(o: JSONObject) = o
