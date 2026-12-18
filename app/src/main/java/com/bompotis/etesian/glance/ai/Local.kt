package com.bompotis.etesian.glance.ai

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * A runtime that runs a model file on the phone. Glance's Gradle builds carry LiteRT-LM (app/src/litert); the ROM's
 * Soong build does not yet, and then [Local.runtime] finds none and "On this phone" says so instead of failing.
 */
interface LocalRuntime {
    /** Loads [path] (seconds for a big model); throws with a readable message when the file is no model it runs. */
    fun load(path: String, cacheDir: String): LocalModel

    companion object {
        /** The class Gradle builds add; found by name, so main code never names the library. */
        const val LITERT = "com.bompotis.etesian.glance.ai.litert.LiteRtRuntime"
    }
}

/** A loaded model: each [chat] answers [messages] (the last is the user's or a tool's) as a fresh conversation. */
interface LocalModel : AutoCloseable {
    /**
     * Streams the answer through [onText] on this thread; returns the whole answer and the tools it called. Stops
     * (returning what came) once [call] is cancelled.
     */
    fun chat(system: String, messages: List<Message>, tools: List<ToolSpec>, call: Call, onText: (String) -> Unit): Reply
}

/**
 * A model Glance offers to download: from Hugging Face's LiteRT community, with its size and SHA-256 (checked after
 * the download), its licence, and whether it can call tools. Only models anyone may download without an account.
 */
data class LocalCatalogue(
    val id: String,
    val name: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val licence: String,
    val tools: Boolean,
    val notes: String,
) {
    /** The file it is kept as. */
    val file: String get() = url.substringAfterLast('/')

    companion object {
        private const val HF = "https://huggingface.co/litert-community"
        val all = listOf(
            LocalCatalogue("qwen3-0.6b", "Qwen3 0.6B", "$HF/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
                343_000_000, "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0", "Apache-2.0", tools = false,
                notes = "The smallest: quick on any phone, short answers"),
            LocalCatalogue("qwen3.5-0.8b", "Qwen3.5 0.8B", "$HF/Qwen3.5-0.8B/resolve/main/Qwen3.5-0.8B_mixed48_h1024.litertlm",
                487_000_000, "61c65dbcaa86461184df1b60a82941c5d3e65fb535411d1b2192ccf222e98b35", "Apache-2.0", tools = false,
                notes = "Small and a little better"),
            LocalCatalogue("gemma-4-e2b", "Gemma 4 E2B", "$HF/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
                2_482_000_000, "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415", "Apache-2.0", tools = true,
                notes = "The best, and it can use tools; needs a phone with 6 GB of memory or more"),
        )

        fun of(file: String) = all.firstOrNull { it.file == file }
    }
}

/**
 * The engine for "On this phone" backends: [Backend.model] names a file in [ModelStore]. One model is loaded at a time,
 * only while chatting: it is released [idleMs] after the last answer, when the chat screen goes away ([release]), or
 * when another model is asked for. Nothing keeps the phone awake for it.
 */
object Local : Engine {
    /** How long a model stays loaded after its last answer; tests shorten it. */
    @Volatile var idleMs = 60_000L

    @Volatile private var app: Context? = null
    fun init(ctx: Context) { if (app == null) app = ctx.applicationContext }

    /** The runtime, when this build carries one. Tests set it. */
    @Volatile var runtime: LocalRuntime? = null
        get() {
            if (field == null) field = runCatching {
                Class.forName(LocalRuntime.LITERT).getDeclaredConstructor().newInstance() as LocalRuntime
            }.getOrNull()
            return field
        }

    fun available() = runtime != null

    private val lock = Any()
    private var loadedPath: String? = null
    private var loaded: LocalModel? = null
    private var idle: ScheduledFuture<*>? = null
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "glance-local-idle").apply { isDaemon = true } }

    /** Where models are kept; tests point it at a folder. */
    @Volatile var store: ModelStore? = null
        get() { if (field == null) app?.let { field = ModelStore(it) }; return field }

    override fun chat(b: Backend, messages: List<Message>, model: String, call: Call, tools: List<ToolSpec>, onText: (String) -> Unit): Reply {
        val rt = runtime ?: throw AiException("This build of Glance cannot run models on the phone")
        val st = store ?: throw AiException("Models are not ready yet")
        if (model.isBlank()) throw AiException("Choose a model first")
        val f = st.file(model)
        if (!f.isFile) throw AiException("The model is not on the phone: download it in Settings → AI")
        val system = (listOf(b.systemPrompt) + messages.filter { it.role == Message.SYSTEM }.map { it.content })
            .map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        val turns = messages.filter { it.role != Message.SYSTEM }
        synchronized(lock) {
            idle?.cancel(false); idle = null
            try {
                val m = loaded?.takeIf { loadedPath == f.path } ?: run {
                    closeLoaded()
                    if (call.cancelled) return Reply("")
                    val l = try { rt.load(f.path, st.cacheDir.path) } catch (e: AiException) { throw e } catch (e: Throwable) {
                        throw AiException("The model could not be loaded: ${e.message ?: e.javaClass.simpleName}")
                    }
                    loaded = l; loadedPath = f.path; l
                }
                return try { m.chat(system, turns, tools, call, onText) } catch (e: AiException) { throw e } catch (e: Throwable) {
                    if (call.cancelled) Reply("") else throw AiException("The model failed: ${e.message ?: e.javaClass.simpleName}")
                }
            } finally {
                idle = timer.schedule({ release() }, idleMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    /** The models on the phone, by file; the catalogue's names where they come from it. */
    override fun models(b: Backend, call: Call): List<Requests.Model> =
        (store ?: throw AiException("Models are not ready yet")).installed().map { Requests.Model(it.name, LocalCatalogue.of(it.name)?.name ?: it.name) }

    /** Lets go of the loaded model (its memory) now. */
    fun release() = synchronized(lock) { idle?.cancel(false); idle = null; closeLoaded() }

    /** Whether a model is in memory: tests, and the settings page. */
    fun isLoaded() = synchronized(lock) { loaded != null }

    private fun closeLoaded() { runCatching { loaded?.close() }; loaded = null; loadedPath = null }
}

/**
 * The model files, in Glance's private storage (files/models): downloaded from the catalogue or copied from a file
 * the user picked. Downloads go to a .part file first and become the model only once the size and SHA-256 match.
 */
class ModelStore(val dir: File, val cacheDir: File) {
    constructor(ctx: Context) : this(File(ctx.filesDir, "models"), File(ctx.cacheDir, "litertlm"))

    init { dir.mkdirs(); cacheDir.mkdirs() }

    /** Model files only: the runtime's own suffix, never a half-done .part. */
    fun installed(): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }?.sortedBy { it.name.lowercase() }.orEmpty()
    fun file(name: String) = File(dir, File(name).name)
    fun has(name: String) = file(name).isFile
    fun delete(name: String) { file(name).delete(); File(dir, File(name).name + PART).delete() }

    /** Room for [bytes] more, with [MARGIN] left for the phone. */
    fun room(bytes: Long) = dir.usableSpace - bytes >= MARGIN

    class Progress(val done: Long, val total: Long)

    /**
     * Downloads [m] (HTTPS only), calling [progress] now and then; checks its size and SHA-256. Throws [AiException];
     * leaves nothing behind when it fails or [call] is cancelled.
     */
    fun download(m: LocalCatalogue, call: Call, progress: (Progress) -> Unit, open: (String) -> java.net.HttpURLConnection = ::https) {
        if (!m.url.startsWith("https://")) throw AiException("Models download over HTTPS only")
        if (!room(m.bytes)) throw AiException("Not enough free space: the model needs ${mb(m.bytes)} MB")
        val part = File(dir, m.file + PART)
        val c = try { open(m.url) } catch (e: Exception) { throw AiException("The download could not start") }
        call.alsoCancel += { runCatching { c.disconnect() } }
        try {
            c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "EtesianGlance")
            val code = c.responseCode
            if (code !in 200..299) throw AiException("The download failed (${code})")
            val md = java.security.MessageDigest.getInstance("SHA-256")
            var done = 0L; var last = 0L
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (!call.cancelled) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); md.update(buf, 0, n); done += n
                        if (done - last >= 4L * 1024 * 1024) { last = done; progress(Progress(done, m.bytes)) }
                    }
                }
            }
            if (call.cancelled) { part.delete(); return }
            progress(Progress(done, m.bytes))
            val sum = md.digest().joinToString("") { "%02x".format(it) }
            if (sum != m.sha256) { part.delete(); throw AiException("The download was damaged (its checksum did not match): try again") }
            if (!part.renameTo(file(m.file))) { part.delete(); throw AiException("The model could not be saved") }
        } catch (e: AiException) {
            part.delete(); throw e
        } catch (e: java.io.IOException) {
            part.delete(); if (call.cancelled) return
            throw AiException(Client.networkError(e))
        } finally { c.disconnect() }
    }

    /** Copies a model file the user picked; [name] must end in .litertlm. Returns the file's name. */
    fun import(name: String, size: Long, input: java.io.InputStream, call: Call = Call()): String {
        val n = File(name).name
        if (!n.endsWith(SUFFIX)) throw AiException("Not a model this phone can run: pick a .litertlm file")
        if (size > 0 && !room(size)) throw AiException("Not enough free space: the model needs ${mb(size)} MB")
        val part = File(dir, n + PART)
        try {
            input.use { i -> part.outputStream().use { o ->
                val buf = ByteArray(256 * 1024)
                while (!call.cancelled) { val k = i.read(buf); if (k < 0) break; o.write(buf, 0, k) }
            } }
            if (call.cancelled) { part.delete(); throw AiException("Stopped") }
            if (!part.renameTo(file(n))) throw AiException("The model could not be saved")
            return n
        } catch (e: java.io.IOException) { part.delete(); throw AiException("The file could not be copied") }
    }

    companion object {
        const val SUFFIX = ".litertlm"
        const val PART = ".part"
        /** Left free after a model: the phone needs room for itself. */
        const val MARGIN = 500L * 1024 * 1024
        fun mb(b: Long) = b / 1_000_000
        private fun https(url: String) = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    }
}

/**
 * What a kept conversation has seen, so the next turn can carry on in it instead of reading the whole chat again: it
 * carries on when the chat is what it saw plus one new message (the user's next one, or a tool's result), with the
 * same instructions and tools. Anything else (an edited or deleted message, another chat, a stopped answer) starts over.
 */
class Turns {
    private var setup: String? = null
    private var seen: List<String> = emptyList()

    /** Whether [messages] carries on what was seen; if not, what was seen is forgotten. */
    fun carriesOn(system: String, tools: List<ToolSpec>, messages: List<Message>): Boolean {
        val ok = setup == setup(system, tools) && messages.size == seen.size + 1 && messages.dropLast(1).map(::key) == seen
        if (!ok) forget()
        return ok
    }

    /** The conversation now holds [messages] and the answer it gave. */
    fun answered(system: String, tools: List<ToolSpec>, messages: List<Message>, reply: Reply) {
        setup = setup(system, tools)
        seen = messages.map(::key) + key(Message.ASSISTANT, reply.text, reply.calls)
    }

    fun forget() { setup = null; seen = emptyList() }

    private fun setup(system: String, tools: List<ToolSpec>) = system + "\u0000" + tools.joinToString("\u0000") { it.name + it.schema }
    private fun key(m: Message) = key(m.role, m.content, if (m.role == Message.ASSISTANT) ToolJson.calls(m) else emptyList()) +
        if (m.role == Message.TOOL) "\u0000" + (ToolJson.of(m)?.first?.name ?: "") else ""
    private fun key(role: String, text: String, calls: List<ToolCall>) =
        role + "\u0000" + text.trim() + calls.joinToString("") { "\u0000" + it.name + it.args().toString() }
}
