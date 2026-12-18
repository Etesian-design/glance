package com.bompotis.etesian.glance.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Searcher
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The phone's own tools, run by Glance: searching what Glance's search sees (only the sources the user switched on and
 * allowed), the date and time, and opening things. Whatever leaves Glance (opening a result, a link, the dialer, a
 * new message) asks the user first ([ToolSpec.confirm]); [start] opens it on the main thread.
 */
class PhoneTools(
    private val ctx: Context,
    private val start: (Intent) -> Unit,
    /** Glance's search: tests give a fake. */
    private val search: (String, Set<Kind>) -> List<Result> = { q, kinds -> defaultSearch(ctx, q, kinds) },
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
    /** The chat running the tools: search leaves it out (the model has it already). */
    private val currentChat: () -> Long = { 0L },
) : Toolbox {

    companion object {
        const val SEARCH = "search_phone"
        const val DATETIME = "get_datetime"
        const val OPEN_RESULT = "open_result"
        const val OPEN_URL = "open_url"
        const val DIAL = "open_dialer"
        const val MESSAGE = "compose_message"
        const val EMAIL = "compose_email"

        /** What the model may ask search for: the sections, by a plain name. */
        val KINDS = linkedMapOf("apps" to Kind.APP, "shortcuts" to Kind.SHORTCUT, "contacts" to Kind.CONTACT,
            "messages" to Kind.MESSAGE, "notifications" to Kind.NOTIFICATION, "settings" to Kind.SETTING,
            "files" to Kind.FILE, "news" to Kind.NEWS, "chats" to Kind.CHAT)

        fun defaultSearch(ctx: Context, q: String, kinds: Set<Kind>): List<Result> {
            val sources = Searcher.all.filter { it.kind in kinds && it.kind != Kind.ASK && it.kind != Kind.WEB }
            return Searcher.search(ctx, q, sources, perSection = 8).flatMap { it.results }
        }

        private fun str(d: String) = "string" to d
    }

    /** The results found in this chat, by the ref the model was given ("r1"…), to open one when asked. */
    private val refs = LinkedHashMap<String, Result>()

    private val specs = listOf(
        ToolSpec(SEARCH, "Search the user's phone: apps, contacts, text messages, notifications, settings pages, files, news " +
            "and earlier AI chats (only what the user let Glance see). Gives each result a ref to open it with $OPEN_RESULT.",
            ToolSpec.schema(mapOf("query" to str("Words to look for"),
                "kinds" to str("Optional: comma-separated sections to search, of ${KINDS.keys.joinToString(", ")}; all when empty")),
                listOf("query"))),
        ToolSpec(DATETIME, "The current date, time, weekday and time zone on the phone.", ToolSpec.schema(emptyMap())),
        ToolSpec(OPEN_RESULT, "Open a result found with $SEARCH on the phone (an app, contact, message, file, setting…). The user confirms.",
            ToolSpec.schema(mapOf("ref" to str("The result's ref, like r1")), listOf("ref")), confirm = true),
        ToolSpec(OPEN_URL, "Open a web address in the user's browser. The user confirms.",
            ToolSpec.schema(mapOf("url" to str("An http or https address")), listOf("url")), confirm = true),
        ToolSpec(DIAL, "Open the phone's dialer with a number typed in (it does not call). The user confirms.",
            ToolSpec.schema(mapOf("number" to str("The phone number")), listOf("number")), confirm = true),
        ToolSpec(MESSAGE, "Open a new text message, written but not sent: the user sends it. The user confirms.",
            ToolSpec.schema(mapOf("to" to str("Phone number"), "text" to str("The message")), listOf("to", "text")), confirm = true),
        ToolSpec(EMAIL, "Open a new email, written but not sent: the user sends it. The user confirms.",
            ToolSpec.schema(mapOf("to" to str("Email address"), "subject" to str("Subject"), "text" to str("The email's text")), listOf("to")), confirm = true),
    )

    override fun specs() = specs

    override fun describe(call: ToolCall): String {
        val a = call.args()
        return when (call.name) {
            SEARCH -> "Searched the phone for “${a.optString("query")}”"
            DATETIME -> "Checked the date and time"
            OPEN_RESULT -> "Open “${refs[a.optString("ref")]?.title ?: a.optString("ref")}”"
            OPEN_URL -> "Open ${a.optString("url")}"
            DIAL -> "Open the dialer with ${a.optString("number")}"
            MESSAGE -> "Write a text message to ${a.optString("to")}"
            EMAIL -> "Write an email to ${a.optString("to")}"
            else -> call.name
        }
    }

    override fun run(call: ToolCall): ToolResult {
        val a = call.args()
        return when (call.name) {
            SEARCH -> search(a)
            DATETIME -> now().let { t ->
                ToolResult(JSONObject().put("datetime", t.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                    .put("weekday", t.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH))
                    .put("time_zone", t.zone.id).toString())
            }
            OPEN_RESULT -> refs[a.optString("ref")]?.let { r -> start(r.open); ToolResult("Opened “${r.title}”") }
                ?: ToolResult("No result ${a.optString("ref")} in this chat: search again", true)
            OPEN_URL -> {
                val u = a.optString("url").trim()
                if (!u.startsWith("http://") && !u.startsWith("https://")) ToolResult("Only http and https addresses", true)
                else { start(Intent(Intent.ACTION_VIEW, Uri.parse(u))); ToolResult("Opened $u") }
            }
            DIAL -> a.optString("number").trim().takeIf { it.isNotEmpty() }?.let { n ->
                start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null))); ToolResult("The dialer shows $n; the user calls")
            } ?: ToolResult("No number", true)
            MESSAGE -> a.optString("to").trim().takeIf { it.isNotEmpty() }?.let { to ->
                start(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", to, null)).putExtra("sms_body", a.optString("text")))
                ToolResult("The message to $to is written; the user sends it")
            } ?: ToolResult("No number", true)
            EMAIL -> a.optString("to").trim().takeIf { it.isNotEmpty() }?.let { to ->
                start(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject")).putExtra(Intent.EXTRA_TEXT, a.optString("text")))
                ToolResult("The email to $to is written; the user sends it")
            } ?: ToolResult("No address", true)
            else -> ToolResult("No such tool: ${call.name}", true)
        }
    }

    private fun search(a: JSONObject): ToolResult {
        val q = a.optString("query").trim()
        if (q.isEmpty()) return ToolResult("Give words to search for", true)
        val asked = a.optString("kinds").split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val kinds = if (asked.isEmpty()) KINDS.values.toSet() else asked.mapNotNull { KINDS[it] }.toSet()
        if (kinds.isEmpty()) return ToolResult("Unknown kinds; use ${KINDS.keys.joinToString(", ")}", true)
        val own = currentChat().takeIf { it != 0L }?.let { "chat:$it" }
        val found = search(q, kinds).filter { own == null || it.key != own }
        if (found.isEmpty()) return ToolResult("Nothing found for “$q” (only sections the user allowed are searched)")
        val out = JSONArray()
        found.take(20).forEach { r ->
            val ref = "r${refs.size + 1}"
            refs[ref] = r
            out.put(JSONObject().put("ref", ref).put("kind", KINDS.entries.firstOrNull { it.value == r.kind }?.key ?: r.kind.name.lowercase())
                .put("title", r.title).apply {
                    if (r.subtitle.isNotEmpty()) put("detail", r.subtitle)
                    if (r.time > 0) put("time", java.time.Instant.ofEpochMilli(r.time).toString())
                })
        }
        return ToolResult(out.toString())
    }
}
