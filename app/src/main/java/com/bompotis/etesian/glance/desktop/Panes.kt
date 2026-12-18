package com.bompotis.etesian.glance.desktop

/**
 * Glance on a desktop (owner 2026-12-18): panes left to right by importance. The cards, then the news in a pane per
 * category or source, merged into one "All news" pane when the window is too narrow for them all. A story opens in a
 * pane of its own right after its list; panes after it hide behind a tab at the right edge, and when there are more
 * panes than room the first ones hide behind a tab at the left edge. The tabs bring them back; closing the article too.
 */
object Panes {
    enum class Kind { CARDS, LIST, ARTICLE }

    /** One pane: [key] stays the same while it is shown (its width is remembered by it). */
    data class Pane(val key: String, val title: String, val kind: Kind)

    /** A group of stories for a pane of its own: by category (World, Technology…) or by source (Google News…). */
    data class Group(val key: String, val title: String)

    /** What is on screen: [shown] left to right, and how many panes are behind each edge's tab. */
    data class Layout(val shown: List<Pane>, val hiddenLeft: Int, val hiddenRight: Int)

    const val CARDS = "cards"
    const val ALL = "all"
    /** The groups that had no pane of their own, together. */
    const val MORE = "more"
    const val ARTICLE = "article"

    /** The narrowest a pane gets, in dp; dragging a divider stops there. */
    const val MIN_DP = 180

    /** How many panes fit across [widthDp]: one on a small window, up to six on a wide monitor. */
    fun capacity(widthDp: Int): Int = when {
        widthDp < 700 -> 1
        widthDp < 1100 -> 2
        widthDp < 1450 -> 3
        widthDp < 1800 -> 4
        widthDp < 2200 -> 5
        else -> 6
    }

    /**
     * The panes before any story is open, with room kept for an article. Every group gets a pane when they all fit;
     * when not, the first ones do and the rest share a "More news" pane; with room for fewer than three lists they
     * all merge into All news. Cards come first when there is room for them beside the news.
     */
    fun base(capacity: Int, groups: List<Group>, hasCards: Boolean, allTitle: String, cardsTitle: String,
             moreTitle: String = allTitle): List<Pane> {
        val cards = if (hasCards && capacity >= 2) listOf(Pane(CARDS, cardsTitle, Kind.CARDS)) else emptyList()
        val room = capacity - cards.size - 1 // one kept for the article
        fun pane(g: Group) = Pane("group:" + g.key, g.title, Kind.LIST)
        val lists = when {
            groups.size > 1 && groups.size <= room -> groups.map(::pane)
            groups.size > 1 && room >= 3 -> groups.take(room - 1).map(::pane) + Pane(MORE, moreTitle, Kind.LIST)
            else -> listOf(Pane(ALL, allTitle, Kind.LIST))
        }
        return cards + lists
    }

    /**
     * With a story open from the list [from] ([open] its title for the pane), the article follows that list and every
     * pane is in one row: a window of [capacity] panes over it. By default the window ends at the article (later panes
     * behind the right tab); [shift] moves it, -1 a pane to the left (a left tab press), +1 back to the right.
     */
    fun layout(capacity: Int, base: List<Pane>, from: String?, open: String?, shift: Int = 0): Layout {
        if (open == null) {
            val shown = base.take(capacity)
            return Layout(shown, 0, base.size - shown.size)
        }
        val at = base.indexOfFirst { it.key == from }.let { if (it < 0) base.lastIndex else it }
        val row = base.take(at + 1) + Pane(ARTICLE, open, Kind.ARTICLE) + base.drop(at + 1)
        val cap = capacity.coerceAtLeast(1)
        // the row ends at the article, unless a tab moved it; moved, it shows as many panes as fit
        val end = if (shift == 0) at + 2 else (at + 2 + shift).coerceIn(minOf(cap, row.size), row.size)
        val first = (end - cap).coerceAtLeast(0)
        val shown = row.subList(first, end)
        return Layout(shown, first, row.size - first - shown.size)
    }

    /**
     * Widths in px for [shown] across [total] px: a pane the user sized keeps its width ([saved], dp); the cards
     * pane is narrow; lists share the rest, an article taking more. None narrower than [MIN_DP].
     */
    fun widths(shown: List<Pane>, total: Int, density: Float, saved: Map<String, Int>): List<Int> {
        val min = (MIN_DP * density).toInt()
        val fixed = shown.map { p -> saved[p.key]?.let { (it * density).toInt().coerceAtLeast(min) }
            ?: if (p.kind == Kind.CARDS) (240 * density).toInt() else null }
        val weight = shown.mapIndexed { i, p -> if (fixed[i] != null) 0f else if (p.kind == Kind.ARTICLE) 1.8f else 1f }
        val left = (total - fixed.sumOf { it ?: 0 }).coerceAtLeast(0)
        val weights = weight.sum()
        val out = shown.indices.map { i -> fixed[i] ?: if (weights > 0) (left * weight[i] / weights).toInt() else 0 }.toMutableList()
        // nothing to share the rest: the last pane takes it, so the row always fills the window
        if (weights == 0f && out.isNotEmpty()) out[out.lastIndex] += left
        return out.map { it.coerceAtLeast(min) }
    }
}

/** Which group a story is in, and the groups in the order their best story comes. */
object Grouping {
    fun key(s: com.bompotis.etesian.glance.news.Story, bySource: Boolean): String = when {
        bySource -> s.lead.origin.name
        s.lead.topic.isNotEmpty() -> s.lead.topic
        s.lead.origin == com.bompotis.etesian.glance.news.Origin.FEEDS -> FEEDS
        else -> OTHER
    }

    fun groups(stories: List<com.bompotis.etesian.glance.news.Story>, bySource: Boolean, title: (String) -> String): List<Panes.Group> =
        // stories without a topic come last: they are the first to share More news
        stories.map { key(it, bySource) }.distinct().sortedBy { it == OTHER }.map { Panes.Group(it, title(it)) }

    /** The stories of the list pane [pane]: All news has them all, More news those of groups without a pane in [panes]. */
    fun of(stories: List<com.bompotis.etesian.glance.news.Story>, pane: String, bySource: Boolean, panes: Collection<String> = emptyList()) = when (pane) {
        Panes.ALL -> stories
        Panes.MORE -> stories.filter { "group:" + key(it, bySource) !in panes }
        else -> stories.filter { "group:" + key(it, bySource) == pane }
    }

    const val FEEDS = "FEEDS"
    /** Stories with no topic from a source that has none (Yahoo News). */
    const val OTHER = "OTHER"
}
