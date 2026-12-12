package com.nizam.app.feature.agent

import android.content.Context
import androidx.appfunctions.AppFunctionContext
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.service.AppFunction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The only status exposed to Android system agents: how many Atlas approvals are waiting. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasPendingApprovalCount(
    /** Number of Atlas actions awaiting the user's decision. */
    val count: Int,
)

/** A note draft submitted by an Android system agent for user approval. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasNoteApprovalRequest(
    /** Short title for the note. */
    val title: String,
    /** Note body; may be empty. */
    val body: String,
)

/** An expense submitted by an Android system agent for user approval. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasExpenseApprovalRequest(
    /** Expense amount in Pakistani rupees (PKR). */
    val amountPkr: Double,
    /** Expense category. */
    val category: String,
    /** Optional note describing the expense; use an empty string when not needed. */
    val note: String,
)

/** Confirms that a request is waiting for approval, not that it has been saved. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasApprovalReceipt(
    /** Identifier of the request in Atlas's approval inbox. */
    val approvalId: String,
    /** Current request state. */
    val state: String,
    /** Explains that Atlas has not applied the write yet. */
    val message: String,
)

/** Something to bring up at a moment, submitted by an Android system agent for user approval. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasMomentRequest(
    /** What to remind the user of, in plain words. */
    val what: String,
    /** The kind of moment: app, person, words, or time. */
    val cueKind: String,
    /** The app name, person's name, words, or for time an ISO date-time like 2026-12-14T17:30. */
    val cue: String,
)

/** Plain text answer from Atlas. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasText(
    /** The text. */
    val text: String,
)

/** A request to use one tool of a repo the user has taken into Atlas. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AtlasRepoToolRequest(
    /** The repo's name in Atlas, as listRepoTools gives it. */
    val module: String,
    /** The tool's name, as listRepoTools gives it. */
    val tool: String,
    /** The tool's arguments as a JSON object, like {"query":"rain"}; use {} for none. */
    val argsJson: String,
)

/**
 * Android system-agent bridge for Atlas.
 *
 * Reads are limited to the count of pending approvals. Note and expense writes are always staged
 * in Atlas's approval inbox and never executed from here. The library's own service hosts these
 * functions; this class only declares them.
 */
class AtlasAppFunctions {

    /** Returns only the number of Atlas actions awaiting user approval. */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun getPendingApprovalCount(appFunctionContext: AppFunctionContext): AtlasPendingApprovalCount =
        withContext(Dispatchers.IO) {
            AtlasPendingApprovalCount(ApprovalInbox.pending(appFunctionContext.context).size)
        }

    /**
     * Stages a note request in Atlas's approval inbox. The note is not saved until the user approves it.
     *
     * @param request Note title and body to stage.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun requestNoteSave(appFunctionContext: AppFunctionContext, request: AtlasNoteApprovalRequest): AtlasApprovalReceipt =
        withContext(Dispatchers.IO) {
            val title = request.title.trim()
            if (title.isEmpty()) {
                throw AppFunctionInvalidArgumentException("A note title is required.")
            }
            if (title.length > 120) {
                throw AppFunctionInvalidArgumentException("The note title must be 120 characters or fewer.")
            }
            if (request.body.length > 8000) {
                throw AppFunctionInvalidArgumentException("The note body must be 8000 characters or fewer.")
            }

            val args = JSONObject()
                .put("title", title)
                .put("body", request.body)
            stageForApproval(
                c = appFunctionContext.context,
                action = "add_note",
                args = args,
                risk = "low",
                purpose = "Save the note requested by an Android system agent.",
            )
        }

    /**
     * Stages a PKR expense request in Atlas's approval inbox. The expense is not logged until the user approves it.
     *
     * @param request PKR amount, category, and optional note to stage.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun requestExpenseLog(appFunctionContext: AppFunctionContext, request: AtlasExpenseApprovalRequest): AtlasApprovalReceipt =
        withContext(Dispatchers.IO) {
            if (!request.amountPkr.isFinite() || request.amountPkr <= 0.0) {
                throw AppFunctionInvalidArgumentException("The PKR amount must be a finite number greater than zero.")
            }
            val category = request.category.trim()
            if (category.isEmpty() || category.length > 64) {
                throw AppFunctionInvalidArgumentException("The category must contain 1 to 64 characters.")
            }
            if (request.note.length > 500) {
                throw AppFunctionInvalidArgumentException("The expense note must be 500 characters or fewer.")
            }

            val args = JSONObject()
                .put("amount", request.amountPkr)
                .put("category", category)
                .put("note", request.note)
            stageForApproval(
                c = appFunctionContext.context,
                action = "log_expense",
                args = args,
                risk = "high",
                purpose = "Log the PKR expense requested by an Android system agent.",
            )
        }

    /**
     * Stages a reminder that waits for a moment (opening an app, a person messaging, words the user says, or a time).
     * Nothing is set until the user approves it in Atlas.
     *
     * @param request What to remind of, and the moment that brings it up.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun requestMoment(appFunctionContext: AppFunctionContext, request: AtlasMomentRequest): AtlasApprovalReceipt =
        withContext(Dispatchers.IO) {
            val what = request.what.trim()
            val kind = request.cueKind.trim().lowercase()
            if (what.isEmpty() || what.length > 300) throw AppFunctionInvalidArgumentException("Say what to remind of, in 300 characters or fewer.")
            if (kind !in setOf("app", "person", "words", "time")) throw AppFunctionInvalidArgumentException("cueKind must be app, person, words or time.")
            if (request.cue.isBlank() || request.cue.length > 80) throw AppFunctionInvalidArgumentException("The cue must contain 1 to 80 characters.")
            gemini("Asked to remember something at a moment")
            val args = JSONObject().put("what", what).put("cue_kind", kind).put("cue", request.cue.trim())
            if (kind == "time") args.put("at", request.cue.trim())
            stageForApproval(appFunctionContext.context, "remember_when", args, "low", "Remind the user at a moment, asked by an Android system agent.")
        }

    /** Lists the tools of repos the user has taken into Atlas and opened to Gemini. Other repos stay hidden. */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun listRepoTools(appFunctionContext: AppFunctionContext): AtlasText =
        withContext(Dispatchers.IO) {
            val c = appFunctionContext.context
            val open = com.nizam.app.feature.repos.RepoStore.let { it.load(c); it.mods.value }.filter { it.on && it.allowed("gemini") }
            gemini("Looked at which repo tools it may use")
            AtlasText(if (open.isEmpty()) "No repos are open to system agents." else open.joinToString("\n") { m ->
                "${m.name}: " + m.tools.joinToString("; ") { t -> "${t.name}(${t.args.joinToString(", ")}) ${t.about.take(80)}" }.ifBlank { "read_screen(); find_text(words)" }
            })
        }

    /**
     * Stages one tool of a repo in Atlas. It runs only after the user approves it in Atlas.
     *
     * @param request The repo, its tool and the tool's arguments.
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun requestRepoTool(appFunctionContext: AppFunctionContext, request: AtlasRepoToolRequest): AtlasApprovalReceipt =
        withContext(Dispatchers.IO) {
            val c = appFunctionContext.context
            val m = com.nizam.app.feature.repos.RepoStore.find(c, request.module)
                ?.takeIf { it.on && it.allowed("gemini") } ?: throw AppFunctionInvalidArgumentException("That repo isn't open to system agents.")
            val args = runCatching { JSONObject(request.argsJson.ifBlank { "{}" }) }.getOrElse { throw AppFunctionInvalidArgumentException("argsJson must be a JSON object.") }
            if (request.tool.isBlank() || request.tool.length > 60) throw AppFunctionInvalidArgumentException("Name the tool.")
            gemini("Asked to use ${m.name}'s tool ${request.tool.take(40)}")
            stageForApproval(c, "module_tool", JSONObject().put("module", m.name).put("tool", request.tool.trim()).put("args", args), "medium",
                "Use a repo's tool, asked by an Android system agent.")
        }

    /**
     * Answers a question from what the user has kept in Atlas, with where each part came from.
     * Off unless the user turned it on in Atlas (Hidden hands).
     *
     * @param question The question, like "when did I last service the car?".
     */
    @AppFunction(isDescribedByKDoc = true)
    suspend fun recallFromAtlas(appFunctionContext: AppFunctionContext, question: String): AtlasText =
        withContext(Dispatchers.IO) {
            val c = appFunctionContext.context
            if (!c.getSharedPreferences("gemini", 0).getBoolean("recall", false))
                return@withContext AtlasText("The user hasn't allowed system agents to ask Atlas about their life. They can allow it in Atlas.")
            if (question.isBlank() || question.length > 300) throw AppFunctionInvalidArgumentException("Ask a question of 1 to 300 characters.")
            gemini("Asked Atlas: ${question.take(60)}")
            val container = (c.applicationContext as com.nizam.app.NizamApplication).container
            val (a, _) = com.nizam.app.feature.next12.Recall.answer(container, question)
            AtlasText(a)
        }

    private fun gemini(what: String) = runCatching { com.nizam.app.feature.lens.Hands.add("Gemini", "sent", what) }

    private fun stageForApproval(
        c: Context,
        action: String,
        args: JSONObject,
        risk: String,
        purpose: String,
    ): AtlasApprovalReceipt {
        val entry = ApprovalInbox.add(
            c = c,
            source = "Android system agent",
            action = action,
            args = args,
            verdict = Reviewer.Verdict(
                risk = risk,
                decision = "ask",
                why = "System-agent writes always wait for your approval in Atlas.",
            ),
            purpose = purpose,
        )
        return AtlasApprovalReceipt(
            approvalId = entry.optString("id"),
            state = "awaiting_user_approval",
            message = "Nothing has been saved yet. Review this request in Atlas's Approvals inbox.",
        )
    }
}