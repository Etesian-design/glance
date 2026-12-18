package com.bompotis.etesian.glance.ai

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest

/** "On this phone" with a fake runtime: loading once, letting go, what the model gets; and the model files. */
class LocalTest {
    private lateinit var dir: File
    private lateinit var store: ModelStore
    private val b = Backend("l1", Providers.ON_DEVICE, "On this phone", "", "small.litertlm", systemPrompt = "Be brief")

    /** Records what it was asked; answers in two pieces, or with a tool call when tools are offered. */
    private class FakeRuntime : LocalRuntime {
        var loads = 0; var closes = 0
        var lastSystem = ""; var lastMessages: List<Message> = emptyList(); var lastTools: List<ToolSpec> = emptyList()
        override fun load(path: String, cacheDir: String): LocalModel {
            if (!File(path).readText().startsWith("model")) throw IllegalStateException("not a model")
            loads++
            return object : LocalModel {
                override fun close() { closes++ }
                override fun chat(system: String, messages: List<Message>, tools: List<ToolSpec>, call: Call, onText: (String) -> Unit): Reply {
                    lastSystem = system; lastMessages = messages; lastTools = tools
                    if (tools.isNotEmpty()) return Reply("", listOf(ToolCall("local-0", tools[0].name, "{}")))
                    onText("Hello "); if (call.cancelled) return Reply("Hello ")
                    onText("there"); return Reply("Hello there")
                }
            }
        }
    }

    private val rt = FakeRuntime()

    @Before fun setUp() {
        dir = Files.createTempDirectory("models").toFile()
        store = ModelStore(File(dir, "models"), File(dir, "cache"))
        File(store.dir, "small.litertlm").writeText("model small")
        Local.store = store; Local.runtime = rt; Local.idleMs = 60_000
    }

    @After fun tearDown() { Local.release(); dir.deleteRecursively() }

    @Test fun streamsAndKeepsTheModelLoadedBetweenAnswers() {
        val pieces = ArrayList<String>()
        val r = Local.chat(b, listOf(Message(Message.SYSTEM, "Use metric"), Message(Message.USER, "hi")), b.model, Call(), emptyList()) { pieces += it }
        assertEquals("Hello there", r.text); assertEquals(listOf("Hello ", "there"), pieces)
        assertEquals("Be brief\n\nUse metric", rt.lastSystem)
        assertEquals(listOf(Message.USER), rt.lastMessages.map { it.role })
        Local.chat(b, listOf(Message(Message.USER, "again")), b.model, Call(), emptyList()) {}
        assertEquals(1, rt.loads); assertTrue(Local.isLoaded())
        Local.release()
        assertEquals(1, rt.closes); assertFalse(Local.isLoaded())
    }

    @Test fun letsGoOfTheModelWhenIdle() {
        Local.idleMs = 50
        Local.chat(b, listOf(Message(Message.USER, "hi")), b.model, Call(), emptyList()) {}
        val until = System.currentTimeMillis() + 2000
        while (Local.isLoaded() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertFalse(Local.isLoaded()); assertEquals(1, rt.closes)
    }

    @Test fun anotherModelReplacesTheLoadedOne() {
        File(store.dir, "big.litertlm").writeText("model big")
        Local.chat(b, listOf(Message(Message.USER, "hi")), b.model, Call(), emptyList()) {}
        Local.chat(b, listOf(Message(Message.USER, "hi")), "big.litertlm", Call(), emptyList()) {}
        assertEquals(2, rt.loads); assertEquals(1, rt.closes)
    }

    @Test fun toolCallsComeBackForTheAgent() {
        val spec = ToolSpec("get_datetime", "now", ToolSpec.schema(emptyMap()))
        val r = Client.turn(b, listOf(Message(Message.USER, "time?")), b.model, Call(), listOf(spec)) {}
        assertEquals("get_datetime", r.calls.single().name)
        assertEquals(listOf("get_datetime"), rt.lastTools.map { it.name })
    }

    @Test fun readableFailures() {
        expect("The model is not on the phone: download it in Settings → AI") { Local.chat(b, listOf(Message(Message.USER, "hi")), "gone.litertlm", Call(), emptyList()) {} }
        expect("Choose a model first") { Local.chat(b, listOf(Message(Message.USER, "hi")), "", Call(), emptyList()) {} }
        File(store.dir, "bad.litertlm").writeText("junk")
        expect("The model could not be loaded: not a model") { Local.chat(b, listOf(Message(Message.USER, "hi")), "bad.litertlm", Call(), emptyList()) {} }
    }

    @Test fun modelsAreTheFilesOnThePhoneWithCatalogueNames() {
        val qwen = LocalCatalogue.all.first()
        File(store.dir, qwen.file).writeText("model")
        File(store.dir, "half.litertlm.part").writeText("x")
        val ms = Local.models(b, Call())
        assertEquals(setOf(qwen.name, "small.litertlm"), ms.map { it.name }.toSet())
        assertTrue(ms.none { it.id.endsWith(".part") })
    }

    @Test fun theEngineIsPickedByThePreset() {
        assertTrue(Client.engine(b) === Local)
        assertTrue(Client.engine(b.copy(provider = Providers.OLLAMA)) === Client.Http)
    }

    @Test fun catalogueIsHttpsWithChecksums() {
        LocalCatalogue.all.forEach {
            assertTrue(it.url.startsWith("https://huggingface.co/"))
            assertEquals(64, it.sha256.length); assertTrue(it.file.endsWith(ModelStore.SUFFIX))
        }
    }

    // --- downloads, against a fake server on this machine (the store insists on https URLs: the fake opens http)

    private fun serve(body: ByteArray, code: Int = 200): Pair<HttpServer, (String) -> HttpURLConnection> {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex -> ex.sendResponseHeaders(code, if (code == 200) body.size.toLong() else -1); if (code == 200) ex.responseBody.use { it.write(body) }; ex.close() }
        s.start()
        return s to { url: String -> URL("http://127.0.0.1:${s.address.port}/" + url.substringAfterLast('/')).openConnection() as HttpURLConnection }
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun downloadChecksTheSumAndKeepsTheFile() {
        val body = ByteArray(300_000) { (it % 251).toByte() }
        val m = LocalCatalogue("t", "Test", "https://example.org/x/test.litertlm", body.size.toLong(), sha(body), "Apache-2.0", false, "")
        val (s, open) = serve(body)
        try {
            var last: ModelStore.Progress? = null
            store.download(m, Call(), { last = it }, open)
            assertTrue(store.has("test.litertlm")); assertEquals(body.size.toLong(), last!!.done)
            assertFalse(File(store.dir, "test.litertlm.part").exists())
        } finally { s.stop(0) }
    }

    @Test fun damagedDownloadLeavesNothing() {
        val body = ByteArray(1000) { 1 }
        val m = LocalCatalogue("t", "Test", "https://example.org/x/test.litertlm", 1000, "0".repeat(64), "Apache-2.0", false, "")
        val (s, open) = serve(body)
        try {
            expect("The download was damaged (its checksum did not match): try again") { store.download(m, Call(), {}, open) }
            assertTrue(store.dir.listFiles()!!.none { it.name.startsWith("test") })
        } finally { s.stop(0) }
    }

    @Test fun refusedDownloadAndPlainHttp() {
        val (s, open) = serve(ByteArray(0), 404)
        try {
            val m = LocalCatalogue("t", "Test", "https://example.org/x/test.litertlm", 10, "0".repeat(64), "", false, "")
            expect("The download failed (404)") { store.download(m, Call(), {}, open) }
            expect("Models download over HTTPS only") { store.download(m.copy(url = "http://example.org/test.litertlm"), Call(), {}, open) }
            expect("Not enough free space: the model needs ${ModelStore.mb(Long.MAX_VALUE / 2)} MB") {
                store.download(m.copy(bytes = Long.MAX_VALUE / 2), Call(), {}, open)
            }
        } finally { s.stop(0) }
    }

    @Test fun cancelledDownloadLeavesNothing() {
        val body = ByteArray(5_000_000) { 2 }
        val m = LocalCatalogue("t", "Test", "https://example.org/x/test.litertlm", body.size.toLong(), sha(body), "", false, "")
        val (s, open) = serve(body)
        try {
            val call = Call(); call.cancel()
            store.download(m, call, {}, open)
            assertFalse(store.has("test.litertlm")); assertFalse(File(store.dir, "test.litertlm.part").exists())
        } finally { s.stop(0) }
    }

    @Test fun importTakesOnlyModelFiles() {
        assertEquals("mine.litertlm", store.import("/sdcard/Download/mine.litertlm", 5, "model".byteInputStream()))
        assertTrue(store.has("mine.litertlm"))
        expect("Not a model this phone can run: pick a .litertlm file") { store.import("notes.txt", 5, "hello".byteInputStream()) }
        store.delete("mine.litertlm"); assertFalse(store.has("mine.litertlm"))
    }

    private fun expect(message: String, f: () -> Unit) {
        try { f(); fail("expected: $message") } catch (e: AiException) { assertEquals(message, e.message) }
    }
}
