package com.bompotis.etesian.glance.news

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.bompotis.etesian.glance.Prefs
import com.bompotis.etesian.glance.R
import com.bompotis.etesian.glance.search.Assistant
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.glance.search.Result
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * The summary of the news (Settings → News summary; off unless switched on). Glance gets the text of the first stories
 * itself: what is kept for reading offline, else the article, opened as the reader opens it and only on Wi-Fi, else the
 * feed's own words. It sends them to an agent in Etesian Messaging ([Digest]) and keeps the last summary in a file,
 * so it can be read offline. What went wrong is kept beside it, in words, and never replaces it or the news.
 *
 * Called from the main thread.
 */
object Summaries {
    private const val TAG = "GlanceSummary"
    /** The stories looked at, from the top, to find enough with a text. */
    private const val LOOK = 12
    /** Articles are fetched for this long at most; then it goes on with those it has. */
    private const val READ_MS = 90_000L
    /** A feed's own words are used when there are at least this many letters. */
    private const val MIN_FEED_TEXT = 80

    /** What is going on: [READING] the stories ([done] of [of]), [WRITING]: waiting for the agent, [by]. */
    class State(val step: Step, val done: Int = 0, val of: Int = 0, val by: String = "")
    enum class Step { IDLE, READING, WRITING }

    /** Why there is no new summary: [words]; [asks]: the Messaging that wants the user's yes first (its package), else "". */
    data class Trouble(val words: String, val asks: String = "")

    /** The file, one write after another; the agent is waited for elsewhere. */
    private val io = Executors.newSingleThreadExecutor()
    private val asker = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    var state = State(Step.IDLE); private set
    private var loaded = false
    private var last: Summary? = null
    private var trouble: Trouble? = null
    private var run: Run? = null

    val busy get() = run != null

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    fun changed() = listeners.forEach { runCatching { it() } }

    private fun file(ctx: Context) = File(ctx.filesDir, "summary.json")

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val o = runCatching { JSONObject(file(ctx).readText()) }.getOrNull() ?: return
        last = runCatching { o.optJSONObject("summary")?.let { Summary.fromJson(it) } }.getOrNull()
        trouble = o.optJSONObject("trouble")?.let { Trouble(it.optString("words"), it.optString("asks")) }
    }

    private fun save(ctx: Context) {
        val o = JSONObject()
        last?.let { o.put("summary", it.toJson()) }
        trouble?.let { o.put("trouble", JSONObject().put("words", it.words).put("asks", it.asks)) }
        val f = file(ctx)
        io.execute { runCatching { f.writeText(o.toString()) }.onFailure { Log.w(TAG, "save", it) } }
    }

    /** The last summary made, if any. */
    fun last(ctx: Context): Summary? { load(ctx); return last }

    /** Why the last try gave none, in words; null when it did, or when the user has to be asked ([permit]). */
    fun trouble(ctx: Context): String? { load(ctx); return trouble?.takeIf { it.asks.isEmpty() }?.words }

    /** Messaging's row that asks the user to allow it first, as under the search's results ([com.bompotis.etesian.glance.search.Permit]). */
    fun permit(ctx: Context): Result? { load(ctx); return trouble?.takeIf { it.asks.isNotEmpty() }?.let {
        Result(Kind.ASK, it.words, pkg = it.asks, score = 1, open = Open.question(ctx, Kind.ASK, ""), key = "access:summary", asks = true) } }

    /** Switched off: nothing of it stays. */
    fun forget(ctx: Context) {
        stop()
        loaded = true; last = null; trouble = null
        val f = file(ctx)
        io.execute { f.delete() }
        changed()
    }

    /** Stops the one being made; nothing changes, and [make]'s caller is told. */
    fun stop() { run?.let { r -> r.stop(); end(r) } }

    /** Makes a new one, unless one is being made. [done] runs when it ends, whatever came of it. */
    fun make(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (run != null || !Prefs.summary(app)) { done(); return }
        load(app)
        val r = Run(app, done).also { run = it }
        set(State(Step.READING))
        r.start()
    }

    private fun set(s: State) { state = s; changed() }

    private fun end(r: Run) {
        if (run !== r) return
        run = null
        set(State(Step.IDLE))
        r.done()
    }

    private class Run(val ctx: Context, val done: () -> Unit) {
        private val asking = Assistant.Asking()
        private var pages: Pages? = null
        private val live get() = run === this
        private var by: Assistant.Enabled? = null
        private var want = Digest.STORIES
        private var window: List<Story> = emptyList()
        /** The stories that have a text, by their place in [window]. */
        private val items = sortedMapOf<Int, Digest.Item>()

        fun stop() {
            pages?.stop(); pages = null
            // Messaging is told off the main thread
            asker.execute { asking.cancel() }
        }

        private fun failed(t: Trouble) { trouble = t; save(ctx); end(this) }
        private fun failed(id: Int, vararg a: Any) = failed(Trouble(ctx.getString(id, *a)))

        fun start() = asker.execute {
            val ready = Assistant.ready(Assistant.phone(ctx), Prefs.summaryAgent(ctx)) { Open.question(ctx, it, "") }
            val on = ready.on
            val stories = if (on == null) emptyList() else NewsStore.stories(ctx).take(LOOK)
            val kept = stories.indices.mapNotNull { i -> kept(stories[i])?.let { i to it } }
            main.post {
                if (!live) return@post
                when {
                    ready.permit != null -> failed(Trouble(ready.permit.title, ready.permit.pkg))
                    ready.denied -> failed(R.string.summary_denied)
                    on == null -> failed(R.string.summary_no_assistant)
                    else -> {
                        by = on; window = stories; items.putAll(kept)
                        want = Digest.stories(on.onPhone).coerceAtMost(stories.size)
                        fetch()
                    }
                }
            }
        }

        private fun item(a: Article, content: String): Digest.Item? =
            Digest.text(content).takeIf { it.isNotEmpty() }?.let { Digest.Item(a.title, a.source, a.link, it) }

        /** The story as it is kept for reading offline. */
        private fun kept(s: Story): Digest.Item? = (listOf(s.lead) + s.others).firstNotNullOfOrNull { a ->
            Offline.load(ctx, a.link)?.let { (_, article) -> item(a, article.content) }
        }

        /** Opens the articles still missing, from the top, until there are enough; never on a network paid by use. */
        private fun fetch() {
            var i = 0
            val until = SystemClock.elapsedRealtime() + READ_MS
            fun next(): Article? {
                var have = items.headMap(i).size
                while (i < window.size && have < want) {
                    val at = i++
                    if (at in items) { have++; continue }
                    if (SystemClock.elapsedRealtime() > until || !Offline.unmetered(ctx)) return null
                    set(State(Step.READING, have, want))
                    return Digest.toFetch(window[at])
                }
                return null
            }
            var first: Article? = next() ?: return write(false)
            val p = Pages(ctx, google = true, more = { first?.also { first = null } ?: next() }, got = { a, _, json ->
                content(json)?.let { item(a, it) }?.let { items[i - 1] = it }
            }, finished = { val consent = pages?.consent == true; pages = null; if (live) write(consent) })
            pages = p
            p.next()
        }

        /** The article's text (HTML) in the extraction's JSON. */
        private fun content(json: String): String? = runCatching { JSONObject(json).optString("content") }.getOrNull()

        private fun write(consent: Boolean) {
            // a feed's own words, where the article could not be had
            window.forEachIndexed { i, s -> if (i !in items) (listOf(s.lead) + s.others).firstOrNull { it.summary.length >= MIN_FEED_TEXT }
                ?.let { items[i] = Digest.Item(it.title, it.source, it.link, it.summary) } }
            val chosen = items.values.take(want)
            val on = by ?: return
            if (chosen.size < Digest.MIN_STORIES) return failed(when {
                consent -> R.string.summary_consent
                !Offline.unmetered(ctx) -> R.string.summary_no_wifi
                else -> R.string.summary_no_articles
            })
            Log.i(TAG, "asking ${on.label} about ${chosen.size} stories")
            set(State(Step.WRITING, by = on.label))
            asker.execute {
                val r = try { kotlin.Result.success(Digest.make(Assistant.phone(ctx), on, chosen, asking, ctx.getString(R.string.summary_title, chosen.size))) } catch (e: IOException) { kotlin.Result.failure(e) }
                main.post {
                    if (!live) return@post
                    val s = r.getOrNull()
                    when {
                        s != null -> { last = s; trouble = null; save(ctx); end(this) }
                        r.isFailure -> failed(Trouble(r.exceptionOrNull()?.message.orEmpty().ifBlank { ctx.getString(R.string.summary_unusable, on.label) }))
                        else -> failed(R.string.summary_unusable, on.label)
                    }
                }
            }
        }
    }
}
