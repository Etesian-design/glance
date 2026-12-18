package com.bompotis.etesian.glance.ai.companion

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.bompotis.etesian.companion.client.Companion
import com.bompotis.etesian.glance.ai.AiException
import com.bompotis.etesian.glance.ai.Call
import com.bompotis.etesian.glance.ai.CcAi
import com.bompotis.etesian.glance.ai.CcBridge
import com.bompotis.etesian.glance.ai.CcResponse
import com.bompotis.etesian.glance.ai.CloudCompanion
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The Etesian Companion app asks Cloud Companion for its AI models (GET /phe/ai) and makes the AI gateway's requests,
 * signed as this phone: Glance binds its bridge only for each request and lets go after. Built into the ROM's Glance only (Android.bp), where
 * etesian-companion-client is; found by name ([CloudCompanion.BRIDGE]).
 */
class CompanionBridge : CcBridge {
    override fun ai(ctx: Context, done: (CcAi?, String?) -> Unit) {
        val c = Companion(ctx.applicationContext)
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish(ai: CcAi?, err: String?) {
            if (finished) return
            finished = true; main.removeCallbacksAndMessages(null); c.unbind(); done(ai, err)
        }
        if (!c.bind()) return finish(null, "The Companion app is not on this phone")
        main.postDelayed({ finish(null, "Cloud Companion did not answer: is this phone paired and online?") }, TIMEOUT_MS)
        c.rest("GET", "/phe/ai", null) { status, body, err ->
            when {
                err != null -> finish(null, err)
                status !in 200..299 -> finish(null, CloudCompanion.httpError(status))
                else -> try { finish(CloudCompanion.parse(body.orEmpty()), null) } catch (e: AiException) { finish(null, e.message) }
            }
        }
    }

    override fun open(ctx: Context, method: String, path: String, body: String?, call: Call): CcResponse {
        val c = Companion(ctx.applicationContext)
        val main = Handler(Looper.getMainLooper())
        val pieces = LinkedBlockingQueue<Piece>()
        val started = CountDownLatch(1)
        var status = 0
        val id = java.util.concurrent.atomic.AtomicInteger(-1)
        val done = { main.post { if (id.get() >= 0) c.cancel(id.get()); c.unbind() } }
        main.post {
            if (!c.bind()) { pieces.put(Piece.End("The Companion app is not on this phone")); started.countDown(); return@post }
            id.set(c.stream(method, path, body, object : Companion.Stream {
                override fun head(status0: Int) { status = status0; started.countDown() }
                override fun data(bytes: ByteArray) { pieces.put(Piece.Data(bytes)) }
                override fun end(err: String?) { pieces.put(Piece.End(err)); started.countDown(); c.unbind() }
            }))
        }
        call.alsoCancel.add { pieces.put(Piece.End(null)); started.countDown(); done() }
        if (!started.await(START_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            done(); throw AiException("Cloud Companion did not answer: is this phone paired and online?")
        }
        if (status == 0) {
            done()
            val first = pieces.poll()
            if (call.cancelled) return CcResponse(0, InputStream.nullInputStream())
            throw AiException((first as? Piece.End)?.err ?: "Cloud Companion could not be reached")
        }
        return CcResponse(status, Pieces(pieces, call) { done() })
    }

    private sealed class Piece {
        class Data(val bytes: ByteArray) : Piece()
        class End(val err: String?) : Piece()
    }

    /** The answer's pieces as a stream; an error the Companion app reports ends it with an IOException. */
    private class Pieces(val q: LinkedBlockingQueue<Piece>, val call: Call, val onClose: () -> Unit) : InputStream() {
        private var cur: ByteArray? = null; private var pos = 0; private var ended = false
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (true) {
                cur?.let { c ->
                    if (pos < c.size) { val n = minOf(len, c.size - pos); System.arraycopy(c, pos, b, off, n); pos += n; return n }
                    cur = null
                }
                if (ended) return -1
                when (val p = q.poll(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: throw IOException("Cloud Companion took too long to answer")) {
                    is Piece.Data -> { cur = p.bytes; pos = 0 }
                    is Piece.End -> { ended = true; if (p.err != null && !call.cancelled) throw IOException(p.err) }
                }
            }
        }
        override fun close() { ended = true; onClose() }
    }

    companion object {
        const val TIMEOUT_MS = 15_000L
        /** Until the answer starts: a model at home may load first. */
        const val START_TIMEOUT_MS = 120_000L
        /** A model may think long between pieces. */
        const val READ_TIMEOUT_MS = 180_000L
    }
}
