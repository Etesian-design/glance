package com.bompotis.etesian.glance.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * A tool the model may call: its [name] as the model sees it, what it does, and its arguments as a JSON Schema.
 * [confirm]: it changes something or leaves Glance (opens an app, a link, the dialer), so the user allows each call.
 */
data class ToolSpec(val name: String, val description: String, val schema: JSONObject, val confirm: Boolean = false) {
    companion object {
        /** A schema of plain properties: name to (type, description); [required] by name. */
        fun schema(props: Map<String, Pair<String, String>>, required: List<String> = emptyList()): JSONObject =
            JSONObject().put("type", "object").put("properties", JSONObject().apply {
                props.forEach { (k, v) -> put(k, JSONObject().put("type", v.first).put("description", v.second)) }
            }).put("required", JSONArray(required))
    }
}

/** A call the model asked for: [arguments] as the JSON text it sent ("{}" when it sent none). */
data class ToolCall(val id: String, val name: String, val arguments: String) {
    fun args(): JSONObject = runCatching { JSONObject(arguments.ifBlank { "{}" }) }.getOrDefault(JSONObject())
}

/** What a call gave back, as text for the model; [isError] when it failed or was not allowed. */
data class ToolResult(val content: String, val isError: Boolean = false)

/** The tools offered in one chat: their specs, and running a call (off the main thread). */
interface Toolbox {
    fun specs(): List<ToolSpec>
    fun run(call: ToolCall): ToolResult
    /** A short line for the chat: "Searched the phone for “x”". */
    fun describe(call: ToolCall): String = call.name
    /** Ends what the toolbox opened for the chat (MCP sessions). */
    fun close() {}

    companion object {
        val NONE = object : Toolbox {
            override fun specs() = emptyList<ToolSpec>()
            override fun run(call: ToolCall) = ToolResult("No such tool: ${call.name}", true)
        }
    }
}

/** Several toolboxes as one: the first that offers a name runs it. */
class Toolboxes(private val all: List<Toolbox>) : Toolbox {
    private fun owner(name: String) = all.firstOrNull { b -> b.specs().any { it.name == name } }
    override fun specs() = all.flatMap { it.specs() }.distinctBy { it.name }
    override fun run(call: ToolCall) = owner(call.name)?.run(call) ?: ToolResult("No such tool: ${call.name}", true)
    override fun describe(call: ToolCall) = owner(call.name)?.describe(call) ?: call.name
    override fun close() = all.forEach { runCatching { it.close() } }
}

/**
 * How tool calls and results live in a [Message]'s extra JSON, so a resumed chat replays them to the API:
 * - an assistant message that called tools: `{"tool_calls": [{"id", "name", "arguments"}]}`;
 * - a tool message (role "tool"): `{"tool_call_id", "name", "arguments", "is_error", "line"}`, its content the result.
 */
object ToolJson {
    fun calls(calls: List<ToolCall>): String = if (calls.isEmpty()) "" else JSONObject().put("tool_calls", JSONArray().apply {
        calls.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("arguments", it.arguments)) }
    }).toString()

    fun calls(m: Message): List<ToolCall> {
        if (m.extra.isBlank()) return emptyList()
        val a = runCatching { JSONObject(m.extra).optJSONArray("tool_calls") }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { ToolCall(it.optString("id"), it.optString("name"), it.optString("arguments", "{}")) }
        }
    }

    /** [line]: what the chat shows for it ("Searched the phone for …"), kept so a resumed chat shows it too. */
    fun result(call: ToolCall, r: ToolResult, line: String = ""): Message = Message(Message.TOOL, r.content,
        JSONObject().put("tool_call_id", call.id).put("name", call.name).put("arguments", call.arguments).put("is_error", r.isError)
            .put("line", line).toString())

    fun line(m: Message): String = runCatching { JSONObject(m.extra).optString("line") }.getOrNull().orEmpty()

    /** A tool message's call (id, name, arguments) and whether it failed. */
    fun of(m: Message): Pair<ToolCall, Boolean>? {
        if (m.role != Message.TOOL) return null
        val o = runCatching { JSONObject(m.extra) }.getOrNull() ?: return null
        return ToolCall(o.optString("tool_call_id"), o.optString("name"), o.optString("arguments", "{}")) to o.optBoolean("is_error")
    }
}
