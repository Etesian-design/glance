package com.bompotis.etesian.glance.ai

/**
 * One request of the user's, answered with tools: the model answers; when it calls tools, each runs (those that
 * [ToolSpec.confirm] only once the user allows them) and the results go back, until it answers without calling any,
 * [MAX_ROUNDS] go by, or [call] is cancelled.
 *
 * A server that refuses the tools (a 400 that names them: an old Ollama, a model without tool support) is asked
 * again once without them; [Listener.toolsDropped] says so.
 */
class Agent(
    private val b: Backend,
    private val model: String,
    private val toolbox: Toolbox,
    private val call: Call,
    private val listener: Listener,
    /** The model, one answer at a time: [Client.turn]; tests give a fake. */
    private val turn: (List<Message>, List<ToolSpec>, (String) -> Unit) -> Reply =
        { messages, tools, onText -> Client.turn(b, messages, model, call, tools, onText) },
) {
    companion object {
        const val MAX_ROUNDS = 8

        /** A 400 about tools: the server or model cannot take them. */
        fun refusesTools(e: AiException) = e.code == 400 && Regex("tool|function", RegexOption.IGNORE_CASE).containsMatchIn(e.detail + " " + e.message)
    }

    interface Listener {
        /** A piece of the answer being written. */
        fun text(piece: String)
        /** The answer is complete: its text and the tools it called (none: the request is answered). */
        fun answered(text: String, calls: List<ToolCall>)
        /** Before a tool that needs the user's yes: blocks until they answer; false (or cancelled) and it does not run. */
        fun allow(call: ToolCall, line: String): Boolean
        /** A tool is running ([line] says what it does). */
        fun running(call: ToolCall, line: String) {}
        /** A tool's result, as it goes back to the model. */
        fun result(call: ToolCall, line: String, result: ToolResult)
        /** Another answer starts (after tool results). */
        fun nextAnswer() {}
        /** The server refused the tools: answered without them. */
        fun toolsDropped() {}
    }

    /** Runs the request; [history] ends with the user's message. Throws [AiException] as [Client.turn] does. */
    fun run(history: List<Message>) {
        val messages = history.toMutableList()
        var specs = if (b.tools) toolbox.specs() else emptyList()
        var round = 0
        while (!call.cancelled) {
            // the tools stay offered (Anthropic wants them while the history holds tool calls); the last round's calls are not run
            val last = round == MAX_ROUNDS - 1
            val reply = try {
                turn(messages, specs, listener::text)
            } catch (e: AiException) {
                if (specs.isEmpty() || !refusesTools(e)) throw e
                specs = emptyList(); listener.toolsDropped()
                turn(messages, specs, listener::text)
            }
            val calls = if (call.cancelled || last) emptyList() else reply.calls
            listener.answered(reply.text, calls)
            if (calls.isEmpty()) return
            messages += Message(Message.ASSISTANT, reply.text, ToolJson.calls(calls))
            for (c in calls) {
                val spec = specs.firstOrNull { it.name == c.name }
                val line = toolbox.describe(c)
                val result = when {
                    call.cancelled -> ToolResult("Stopped by the user", true)
                    spec == null -> ToolResult("No such tool: ${c.name}", true)
                    spec.confirm && !listener.allow(c, line) -> ToolResult("The user did not allow this", true)
                    call.cancelled -> ToolResult("Stopped by the user", true)
                    else -> { listener.running(c, line); runCatching { toolbox.run(c) }.getOrElse { ToolResult(it.message ?: "The tool failed", true) } }
                }
                listener.result(c, line, result)
                messages += ToolJson.result(c, result, line)
            }
            if (call.cancelled) return
            round++
            listener.nextAnswer()
        }
    }
}
