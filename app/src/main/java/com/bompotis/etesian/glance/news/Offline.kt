package com.bompotis.etesian.glance.news

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bompotis.etesian.glance.Prefs
import com.bompotis.etesian.glance.Reader
import com.bompotis.etesian.glance.ReaderActivity
import java.io.File

/**
 * Reading offline: after a refresh, on Wi-Fi (an unmetered network) and out of battery saver, the new articles of
 * the subscriptions marked "Keep for offline reading" are opened out of sight, one at a time, and the reader's
 * own extraction ([Reader.EXTRACT] over Readability) is kept so the reader opens them with no network.
 *
 * Never Google News' links: they reach the publisher only through Google's page script. A site that answers
 * 403 or 429 is left alone for the rest of the run.
 */
object Offline {
    private const val TAG = "GlanceOffline"
    private const val PER_RUN = 30

    @Volatile var running = false; private set
    private val main = Handler(Looper.getMainLooper())

    fun store(ctx: Context) = OfflineStore(File(ctx.filesDir, "offline"))

    /** The kept article for a link, if there is one: where it landed, and what the reader shows. */
    fun load(ctx: Context, link: String): Pair<String, ReaderActivity.Article>? {
        val s = store(ctx).get(link) ?: return null
        val a = Reader.parse(org.json.JSONObject.quote(s.article)) ?: return null
        return s.landed.ifEmpty { link } to a
    }

    fun allowedNow(ctx: Context): Boolean =
        unmetered(ctx) && !ctx.getSystemService(PowerManager::class.java).isPowerSaveMode

    /** On Wi-Fi, or another network that is not paid by use. */
    fun unmetered(ctx: Context): Boolean =
        ctx.getSystemService(ConnectivityManager::class.java).let { it.activeNetwork != null && !it.isActiveNetworkMetered }

    /** What may be kept: posts of offline subscriptions (and Yahoo's, if switched on); never Google's. */
    fun wanted(articles: List<Article>, offlineFeeds: Set<String>, yahoo: Boolean): List<Article> = articles
        .filter { (it.origin == Origin.FEEDS && it.feed in offlineFeeds) || (yahoo && it.origin == Origin.YAHOO) }
        .filter { !Uri.parse(it.link).host.orEmpty().endsWith("news.google.com") }
        .sortedByDescending { it.time }

    /** Called after a refresh, from any thread. [done] runs on the main thread when the run ends. */
    fun prefetch(ctx: Context, articles: List<Article>, done: () -> Unit) {
        val app = ctx.applicationContext
        if (running) return
        val store = store(app)
        val todo = wanted(articles, Subscriptions.all(app).filter { it.offline }.map { it.url }.toSet(), Prefs.yahooOffline(app))
            .filter { !store.has(it.link) }.take(PER_RUN)
        store.evict()
        if (todo.isEmpty() || !allowedNow(app)) return
        running = true
        val queue = ArrayDeque(todo)
        main.post {
            Pages(app, more = { if (allowedNow(app)) queue.removeFirstOrNull() else null }, got = { a, landed, article ->
                runCatching { store.put(a.link, landed, article) }.onFailure { Log.w(TAG, "save", it) }
            }, finished = { running = false; done() }).next()
        }
    }
}

/**
 * Opens articles out of sight, one at a time, and takes the text out with the reader's own extraction ([Reader.EXTRACT]
 * over Readability). [more] gives the article to open (null: enough), [got] what was found: where the page landed and
 * the extraction's JSON. A site that answers 403 or 429 is left alone for the rest of the run. [google]: Google News'
 * links too, waiting for Google's page to pass on to the publisher as the reader does; without it they are not to be
 * given. Main thread only.
 */
@SuppressLint("SetJavaScriptEnabled")
class Pages(private val ctx: Context, private val google: Boolean = false, private val more: () -> Article?,
            private val got: (Article, landed: String, article: String) -> Unit, private val finished: () -> Unit) {
    companion object {
        private const val TAG = "GlanceOffline"
        private const val PAGE_TIMEOUT_MS = 25_000L
        private const val SETTLE_MS = 1500L
    }

    private val main = Handler(Looper.getMainLooper())
    private val blocked = HashSet<String>()
    private var current: Article? = null
    private var landed = ""
    private var token = 0
    /** Google asked about its cookies, which only the user can answer (in the reader): its links lead nowhere until then. */
    var consent = false; private set
    private val script by lazy { ctx.assets.open("readability/Readability.js").reader().use { it.readText() } }
    private val web = WebView(ctx).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.blockNetworkImage = true
        settings.mediaPlaybackRequiresUserGesture = true
        settings.javaScriptCanOpenWindowsAutomatically = false
        layout(0, 0, 1080, 2000)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                r.url.scheme != "http" && r.url.scheme != "https"
            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, resp: WebResourceResponse) {
                if (r.isForMainFrame && (resp.statusCode == 403 || resp.statusCode == 429)) {
                    blocked += host(r.url.toString()); Log.i(TAG, "${resp.statusCode} from ${r.url.host}: backing off")
                    skip()
                }
            }
            override fun onPageFinished(v: WebView, url: String) {
                if (current == null || url == "about:blank") return
                if (google && host(url).startsWith("consent.")) {
                    consent = true; blocked += "news.google.com"
                    skip(); return
                }
                if (google && host(url) == "news.google.com") return
                landed = url
                val t = token
                main.postDelayed({ if (t == token) extract() }, SETTLE_MS)
            }
        }
    }

    private fun host(u: String) = Uri.parse(u).host.orEmpty().removePrefix("www.")

    /** Starts, and goes on to the next article. */
    fun next() {
        token++
        current = null
        var a = more()
        while (a != null && host(a.link) in blocked) a = more()
        val art = a ?: run { web.destroy(); finished(); return }
        current = art; landed = art.link
        val t = token
        main.postDelayed({ if (t == token) skip() }, PAGE_TIMEOUT_MS)
        web.loadUrl(art.link)
    }

    /** Ends the run where it is; [finished] is not called. */
    fun stop() { token++; current = null; web.stopLoading(); web.destroy() }

    private fun skip() { val t = token; web.stopLoading(); main.post { if (t == token) next() } }

    private fun extract() {
        val a = current ?: return
        val t = token
        web.evaluateJavascript(script + "\n" + Reader.EXTRACT) { raw ->
            if (t != token) return@evaluateJavascript
            val parsed = Reader.parse(raw)
            if (parsed != null && parsed.length >= ReaderActivity.MIN_ARTICLE)
                runCatching { org.json.JSONTokener(raw).nextValue() as String }.getOrNull()?.let { got(a, landed, it) }
            skip()
        }
    }
}
