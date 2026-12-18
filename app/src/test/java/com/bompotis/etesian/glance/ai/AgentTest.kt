package com.bompotis.etesian.glance.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool loop with a scripted model and fake tools. */
class AgentTest {
    private val b = Backend("b", Providers.OPENAI, "O", "", "gpt")
    private val log = ArrayList<String>()

    private inner class Box : Toolbox {
        override fun specs() = listOf(ToolSpec("look", "Look", ToolSpec.schema(emptyMap())), ToolSpec("open", "Open", ToolSpec.schema(emptyMap()), confirm = true))
        override fun run(call: ToolCall): ToolResult { log += "ran ${call.name}"; return ToolResult("${call.name} done") }
        override fun describe(call: ToolCall) = "line ${call.name}"
    }

    private inner class L(val yes: Boolean = true) : Agent.Listener {
        override fun text(piece: String) { log += "text $piece" }
        override fun answered(text: String, calls: List<ToolCall>) { log += "answered $text ${calls.map { it.name }}" }
        override fun allow(call: ToolCall, line: String): Boolean { log += "ask $line"; return yes }
        override fun result(call: ToolCall, line: String, result: ToolResult) { log += "result ${call.name} ${result.isError}" }
        override fun nextAnswer() { log += "next" }
        override fun toolsDropped() { log += "dropped" }
    }

    @Test fun callsRunAndResultsGoBack() {
        val seen = ArrayList<List<Message>>()
        val script = ArrayDeque(listOf(Reply("", listOf(ToolCall("1", "look", "{}"), ToolCall("2", "open", "{}"))), Reply("All done")))
        Agent(b, "gpt", Box(), Call(), L()) { ms, tools, onText ->
            seen += ms.toList(); assertEquals(2, tools.size)
            script.removeFirst().also { r -> if (r.text.isNotEmpty()) onText(r.text) }
        }.run(listOf(Message(Message.USER, "go")))
        assertEquals(listOf("answered  [look, open]", "ran look", "result look false", "ask line open", "ran open", "result open false",
            "next", "text All done", "answered All done []"), log)
        val second = seen[1]
        assertEquals(listOf(Message.USER, Message.ASSISTANT, Message.TOOL, Message.TOOL), second.map { it.role })
        assertEquals("look done", second[2].content)
    }

    @Test fun deniedToolIsNotRun() {
        val script = ArrayDeque(listOf(Reply("", listOf(ToolCall("2", "open", "{}"))), Reply("ok")))
        var results: List<Message> = emptyList()
        Agent(b, "gpt", Box(), Call(), L(yes = false)) { ms, _, _ -> results = ms; script.removeFirst() }.run(listOf(Message(Message.USER, "go")))
        assertTrue("ran open" !in log)
        assertTrue(ToolJson.of(results.last())!!.second)
        assertEquals("The user did not allow this", results.last().content)
    }

    @Test fun roundCapStopsALoopingModel() {
        var turns = 0
        Agent(b, "gpt", Box(), Call(), L()) { _, _, _ -> turns++; Reply("", listOf(ToolCall("$turns", "look", "{}"))) }
            .run(listOf(Message(Message.USER, "go")))
        assertEquals(Agent.MAX_ROUNDS, turns)
        assertEquals(Agent.MAX_ROUNDS - 1, log.count { it == "ran look" })
    }

    @Test fun serverRefusingToolsIsAskedAgainWithout() {
        val offered = ArrayList<Int>()
        Agent(b, "gpt", Box(), Call(), L()) { _, tools, _ ->
            offered += tools.size
            if (tools.isNotEmpty()) throw AiException("bad", 400, "registry.ollama.ai/library/x does not support tools")
            Reply("plain")
        }.run(listOf(Message(Message.USER, "go")))
        assertEquals(listOf(2, 0), offered)
        assertTrue("dropped" in log)
    }

    @Test fun otherErrorsAreNotRetried() {
        var n = 0
        val e = runCatching { Agent(b, "gpt", Box(), Call(), L()) { _, _, _ -> n++; throw AiException("no", 401, "bad key") }.run(listOf(Message(Message.USER, "go"))) }
        assertTrue(e.exceptionOrNull() is AiException); assertEquals(1, n)
    }

    @Test fun backendWithoutToolsOffersNone() {
        Agent(b.copy(tools = false), "gpt", Box(), Call(), L()) { _, tools, _ -> assertTrue(tools.isEmpty()); Reply("x") }.run(listOf(Message(Message.USER, "go")))
    }

    @Test fun cancelledStopsBeforeRunningTools() {
        val c = Call()
        Agent(b, "gpt", Box(), c, L()) { _, _, _ -> c.cancel(); Reply("", listOf(ToolCall("1", "look", "{}"))) }.run(listOf(Message(Message.USER, "go")))
        assertTrue("ran look" !in log)
    }
}
