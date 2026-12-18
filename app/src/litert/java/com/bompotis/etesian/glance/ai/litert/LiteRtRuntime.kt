package com.bompotis.etesian.glance.ai.litert

import com.bompotis.etesian.glance.ai.AiException
import com.bompotis.etesian.glance.ai.Call
import com.bompotis.etesian.glance.ai.LocalModel
import com.bompotis.etesian.glance.ai.LocalRuntime
import com.bompotis.etesian.glance.ai.Message
import com.bompotis.etesian.glance.ai.Reply
import com.bompotis.etesian.glance.ai.ToolCall
import com.bompotis.etesian.glance.ai.ToolJson
import com.bompotis.etesian.glance.ai.ToolSpec
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.tool
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.google.ai.edge.litertlm.Message as LMessage
import com.google.ai.edge.litertlm.ToolCall as LToolCall

/**
 * LiteRT-LM (Google AI Edge, Apache-2.0), on the CPU: the same on every phone, and no GPU driver can take the app
 * down with it. Each answer is a fresh conversation holding the chat so far; Glance runs the tools itself
 * (automatic tool calling off), as it does for every backend.
 */
class LiteRtRuntime : LocalRuntime {
    override fun load(path: String, cacheDir: String): LocalModel {
        val engine = Engine(EngineConfig(path, Backend.CPU(), null, null, null, null, cacheDir))
        try { engine.initialize() } catch (e: Throwable) {
            runCatching { engine.close() }
            throw AiException("The model could not be loaded: ${e.message ?: "it may be damaged or made for another kind of phone"}")
        }
        return Loaded(engine)
    }

    private class Loaded(private val engine: Engine) : LocalModel {
        override fun close() = engine.close()

        override fun chat(system: String, messages: List<Message>, tools: List<ToolSpec>, call: Call, onText: (String) -> Unit): Reply {
            val last = messages.lastOrNull() ?: return Reply("")
            val history = messages.dropLast(1).map(::convert)
            val config = ConversationConfig(
                systemInstruction = if (system.isEmpty()) null else Contents.of(system),
                initialMessages = history,
                tools = tools.map { tool(Spec(it)) },
                automaticToolCalling = false, // Glance's Agent runs the calls, asking the user first where it must
                // no hidden reasoning: on a phone's CPU it takes minutes before the first word, and the chat shows none
                thinkingConfig = ThinkingConfig(false),
                maxOutputToken = MAX_OUTPUT,
            )
            val text = StringBuilder()
            val calls = ArrayList<ToolCall>()
            var error: Throwable? = null
            val done = CountDownLatch(1)
            engine.createConversation(config).use { conv ->
                val stop: () -> Unit = { runCatching { conv.cancelProcess() } }
                call.alsoCancel += stop
                try {
                    conv.sendMessageAsync(convert(last), object : MessageCallback {
                        override fun onMessage(message: LMessage) {
                            if (call.cancelled) return
                            val piece = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                            if (piece.isNotEmpty()) { text.append(piece); onText(piece) }
                            message.toolCalls.forEach { calls += ToolCall("local-${calls.size}-${System.nanoTime()}", it.name, JSONObject(it.arguments).toString()) }
                        }
                        override fun onDone() { done.countDown() }
                        override fun onError(throwable: Throwable) { error = throwable; done.countDown() }
                    })
                    // the callback comes on the runtime's thread: wait here, so the answer streams on the caller's
                    while (!done.await(100, TimeUnit.MILLISECONDS)) if (call.cancelled) { stop(); done.await(2, TimeUnit.SECONDS); break }
                } finally { call.alsoCancel -= stop }
            }
            if (call.cancelled) return Reply(text.toString())
            error?.let { throw AiException("The model failed: ${it.message ?: it.javaClass.simpleName}") }
            return Reply(text.toString(), calls)
        }

        /** Glance's message as LiteRT-LM's: text, the tool calls an answer made, a tool's result. */
        private fun convert(m: Message): LMessage = when (m.role) {
            Message.ASSISTANT -> {
                val calls = ToolJson.calls(m).map { LToolCall(it.name, toMap(it.args())) }
                if (calls.isEmpty()) LMessage.model(m.content) else LMessage.model(Contents.of(m.content), calls, emptyMap())
            }
            Message.TOOL -> LMessage.tool(Contents.of(Content.ToolResponse(ToolJson.of(m)?.first?.name ?: "tool", m.content)))
            else -> LMessage.user(m.content)
        }
    }

    /** A Glance tool as an OpenAPI tool: described only; [execute] never runs with automatic calling off. */
    private class Spec(private val s: ToolSpec) : OpenApiTool {
        override fun getToolDescriptionJsonString(): String =
            JSONObject().put("name", s.name).put("description", s.description).put("parameters", s.schema).toString()
        override fun execute(paramsJsonString: String): String = "{\"error\":\"not run here\"}"
    }

    companion object {
        /** Long enough for a full answer; a small model that loops stops here instead of running on. */
        const val MAX_OUTPUT = 1024
        fun toMap(o: JSONObject): Map<String, Any?> = o.keys().asSequence().associateWith { k -> plain(o.opt(k)) }
        private fun plain(v: Any?): Any? = when (v) {
            is JSONObject -> toMap(v)
            is JSONArray -> (0 until v.length()).map { plain(v.opt(it)) }
            JSONObject.NULL -> null
            else -> v
        }
    }
}
