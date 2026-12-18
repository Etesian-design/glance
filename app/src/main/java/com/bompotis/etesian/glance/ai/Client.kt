package com.bompotis.etesian.glance.ai

import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A failure worth showing as it is: what went wrong in words, never a stack trace. */
class AiException(message: String, val code: Int = 0, val detail: String = "") : IOException(message)

/** One answer: its text, and the tools it called (then it waits for their results). */
data class Reply(val text: String, val calls: List<ToolCall> = emptyList())

/** One request in flight: [cancel] stops it at once, from any thread. */
class Call {
    @Volatile var cancelled = false
        private set
    @Volatile internal var connection: HttpURLConnection? = null
    /** Also stopped on [cancel]: the tools' own requests (MCP). */
    val alsoCancel = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun cancel() { cancelled = true; runCatching { connection?.disconnect() }; alsoCancel.forEach { runCatching { it() } } }
}

/**
 * What talks to a model. HTTP for every preset now; a model on the phone (LiteRT-LM, llama.cpp) is another
 * implementation later, picked by [Client.engine].
 */
interface Engine {
    /**
     * Streams the answer to [messages], offering [tools]: [onText] for each piece, on this thread. Returns the whole
     * answer and the tool calls it made; throws
     * [AiException] with a readable message. Stops quietly (returning what came) when [call] is cancelled.
     */
    fun chat(b: Backend, messages: List<Message>, model: String, call: Call, tools: List<ToolSpec>, onText: (String) -> Unit): Reply
    fun models(b: Backend, call: Call = Call()): List<Requests.Model>
}

object Client {
    var connectTimeoutMs = 10_000
    /** A model at home may think long before its first word. */
    var readTimeoutMs = 120_000

    fun engine(b: Backend): Engine = if (b.preset.style == ApiStyle.ON_DEVICE) Local else Http

    fun chat(b: Backend, messages: List<Message>, model: String = b.model, call: Call = Call(), onText: (String) -> Unit = {}): String =
        engine(b).chat(b, messages, model, call, emptyList(), onText).text

    /** One answer with [tools] offered: its text and the calls it made. */
    fun turn(b: Backend, messages: List<Message>, model: String = b.model, call: Call = Call(), tools: List<ToolSpec> = emptyList(),
             onText: (String) -> Unit = {}): Reply = engine(b).chat(b, messages, model, call, tools, onText)

    fun models(b: Backend, call: Call = Call()) = engine(b).models(b, call)

    /** Whether the backend answers with its key: its model list, which costs nothing. */
    fun test(b: Backend): Int = models(b).size

    object Http : Engine {
        override fun chat(b: Backend, messages: List<Message>, model: String, call: Call, tools: List<ToolSpec>, onText: (String) -> Unit): Reply {
            if (model.isBlank()) throw AiException("Choose a model first")
            val r = Requests.chat(b, messages, model, tools)
            // tool calls by their index in the answer: id, name, the arguments' pieces
            val ids = sortedMapOf<Int, String>(); val names = HashMap<Int, String>(); val args = HashMap<Int, StringBuilder>()
            val out = StringBuilder()
            var error: String? = null
            var done = false
            val parser = SseParser { event, data ->
                for (c in Events.all(b.preset.style, event, data)) when (c) {
                    is Chunk.Text -> if (!done && !call.cancelled) { out.append(c.text); onText(c.text) }
                    is Chunk.Done -> done = true
                    is Chunk.Error -> error = c.message
                    is Chunk.ToolStart -> {
                        if (c.id.isNotEmpty() || c.index !in ids) ids[c.index] = c.id.ifEmpty { ids[c.index].orEmpty() }
                        if (c.name.isNotEmpty()) names[c.index] = names[c.index].orEmpty() + c.name
                    }
                    is Chunk.ToolArgs -> { if (c.index !in ids) ids[c.index] = ""; args.getOrPut(c.index) { StringBuilder() }.append(c.json) }
                    is Chunk.Stop -> {}
                }
            }
            open(b, r, call) { input ->
                input.reader(Charsets.UTF_8).use { rd ->
                    val buf = CharArray(2048)
                    while (!call.cancelled && !done && error == null) {
                        val n = rd.read(buf)
                        if (n < 0) { parser.finish(); break }
                        parser.feed(java.nio.CharBuffer.wrap(buf, 0, n))
                    }
                }
            }
            error?.let { throw AiException(it) }
            val calls = ids.mapNotNull { (i, id) ->
                val name = names[i] ?: return@mapNotNull null
                ToolCall(id.ifEmpty { "call_$i" }, name, args[i]?.toString().orEmpty().ifBlank { "{}" })
            }
            return Reply(out.toString(), if (call.cancelled) emptyList() else calls)
        }

        override fun models(b: Backend, call: Call): List<Requests.Model> {
            var last: AiException? = null
            for (r in Requests.models(b)) {
                try {
                    var body = ""
                    open(b, r, call) { input -> body = input.reader(Charsets.UTF_8).use { it.readText() } }
                    return runCatching { Requests.parseModels(body) }.getOrElse { throw AiException("The server's model list was not understood") }
                } catch (e: AiException) { last = e }
            }
            throw last ?: AiException("No models")
        }

        /** Sends [r] and gives the answer's body to [read] when it answered 2xx; any failure as an [AiException]. */
        private fun open(b: Backend, r: Request, call: Call, read: (java.io.InputStream) -> Unit) {
            if (call.cancelled) return
            if (CloudCompanion.viaBridge(b)) return bridged(r, call, read)
            val c = try { URL(r.url).openConnection() as HttpURLConnection } catch (e: Exception) {
                throw AiException("The server address is not valid")
            }
            call.connection = c
            try {
                c.connectTimeout = connectTimeoutMs; c.readTimeout = readTimeoutMs
                c.requestMethod = r.method
                c.instanceFollowRedirects = true
                r.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (r.body != null) {
                    c.doOutput = true
                    val bytes = r.body.toByteArray(Charsets.UTF_8)
                    c.outputStream.use { it.write(bytes) }
                }
                val code = c.responseCode
                if (code !in 200..299) {
                    val body = runCatching { c.errorStream?.reader(Charsets.UTF_8)?.use { it.readText() } }.getOrNull().orEmpty()
                    val detail = Requests.errorMessage(body)
                    throw AiException(httpError(code, detail), code, detail ?: body.take(500))
                }
                read(c.inputStream)
            } catch (e: AiException) {
                throw e
            } catch (e: IOException) {
                if (call.cancelled) return
                throw AiException(networkError(e))
            } finally {
                call.connection = null
                c.disconnect()
            }
        }
    }

    /**
     * [r] through the Companion app to Cloud Companion's gateway, signed as the phone: the same answers as over HTTP,
     * streamed the same way.
     */
    private fun bridged(r: Request, call: Call, read: (java.io.InputStream) -> Unit) {
        val bridge = CloudCompanion.bridge ?: throw AiException("This Glance can't reach Cloud Companion through the Companion app: use its address and an API key")
        val ctx = CloudCompanion.app ?: throw AiException("Cloud Companion is not ready yet: try again")
        val res = try { bridge.open(ctx, r.method, CloudCompanion.path(r.url), r.body, call) } catch (e: AiException) {
            if (call.cancelled) return else throw e
        }
        try {
            if (res.status !in 200..299) {
                val body = runCatching { res.body.reader(Charsets.UTF_8).use { it.readText() } }.getOrNull().orEmpty()
                val detail = Requests.errorMessage(body)
                throw AiException(httpError(res.status, detail), res.status, detail ?: body.take(500))
            }
            read(res.body)
        } catch (e: AiException) {
            throw e
        } catch (e: java.io.IOException) {
            if (call.cancelled) return
            throw AiException(e.message ?: "Cloud Companion could not be reached")
        } finally { runCatching { res.body.close() } }
    }

    /** What an HTTP status means for the user, with the server's own words when it gave some. */
    fun httpError(code: Int, detail: String?): String {
        val what = when (code) {
            400 -> "The server did not accept the request"
            401, 403 -> "The API key was refused: check it in Settings"
            404 -> "Not found: check the model and the server address"
            408, 504 -> "The server took too long"
            413 -> "The conversation is too long for this model"
            429 -> "Too many requests or no credit left: try again later"
            in 500..599 -> "The server had a problem ($code)"
            else -> "The server answered $code"
        }
        return if (detail.isNullOrBlank()) what else "$what. ${detail.trim().take(200)}"
    }

    fun networkError(e: IOException): String = when (e) {
        is ConnectException, is NoRouteToHostException -> "The server is not reachable: is it running, and is the address right?"
        is UnknownHostException -> "The server is not reachable: no such address, or no connection"
        is SocketTimeoutException -> "The server took too long to answer"
        is SSLException -> "A secure connection to the server failed"
        else -> "The connection failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
