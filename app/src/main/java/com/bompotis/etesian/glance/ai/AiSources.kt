package com.bompotis.etesian.glance.ai

import android.content.Context
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Match
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.glance.search.Result
import com.bompotis.etesian.glance.search.Source

/** Earlier chats whose messages hold what is typed (Settings → AI → Chats in search); from 3 letters. */
object ChatsSource : Source {
    override val kind = Kind.CHAT
    override fun available(ctx: Context) = Ai.config(ctx).chatsInSearch()
    override fun search(ctx: Context, query: String, limit: Int): List<Result> {
        if (query.trim().length < 3) return emptyList()
        return ChatStore.of(ctx).search(query, limit).map { h ->
            Result(Kind.CHAT, h.chat.title, h.snippet, pkg = ctx.packageName, time = h.chat.updated,
                score = maxOf(Match.score(query, h.chat.title), Match.CONTAINS),
                open = Open.intent(ctx, ChatActivity.open(ctx, h.chat.id, h.messageId)), key = "chat:${h.chat.id}")
        }
    }
}

/** "Ask Claude": the query as a new chat with the default backend; only once a backend is set up. */
object AskSource : Source {
    override val kind = Kind.ASK
    override fun available(ctx: Context) = Ai.enabled(ctx)
    override fun search(ctx: Context, query: String, limit: Int): List<Result> {
        val q = query.trim()
        val b = Ai.config(ctx).default() ?: return emptyList()
        if (q.isEmpty()) return emptyList()
        return listOf(Result(Kind.ASK, "Ask ${b.label}", "“$q”", pkg = ctx.packageName, score = 1,
            open = Open.intent(ctx, ChatActivity.ask(ctx, q, b.id)), key = "ask:$q"))
    }

    /** Ask as you type waits for a question: at least [WORDS] words, or one ending in "?". */
    const val WORDS = 3
    fun worthAsking(q: String): Boolean {
        val t = q.trim()
        return t.endsWith("?") && t.length > 1 || t.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } } >= WORDS
    }
}
