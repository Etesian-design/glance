package com.bompotis.etesian.glance.desktop

import com.bompotis.etesian.glance.desktop.Panes.Group
import org.junit.Assert.assertEquals
import org.junit.Test

class PanesTest {
    private val groups = listOf(Group("WORLD", "World"), Group("TECHNOLOGY", "Technology"), Group("SCIENCE", "Science"))
    private fun base(cap: Int, g: List<Group> = groups, cards: Boolean = true) = Panes.base(cap, g, cards, "All news", "Today")
    private fun keys(l: List<Panes.Pane>) = l.map { it.key }

    @Test fun capacityGrowsWithTheWindow() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6), listOf(600, 900, 1260, 1560, 2000, 2560).map(Panes::capacity))
    }

    @Test fun groupsMergeIntoAllNewsAsTheWindowNarrows() {
        assertEquals(listOf("all"), keys(base(1)))
        assertEquals(listOf("cards", "all"), keys(base(2)))
        assertEquals(listOf("cards", "all"), keys(base(3)))
        assertEquals(listOf("cards", "all"), keys(base(4)))   // 3 groups + cards leave no room for an article
        assertEquals(listOf("cards", "group:WORLD", "group:TECHNOLOGY", "group:SCIENCE"), keys(base(5)))
        assertEquals(listOf("cards", "all"), keys(base(6, groups.take(1))))   // one group is just all the news
        assertEquals(listOf("all"), keys(base(3, cards = false)).take(1))
        // more groups than fit: the first ones get panes, the rest share More news
        val six = groups + listOf(Group("BUSINESS", "Business"), Group("NATION", "U.S."), Group("OTHER", "More news"))
        assertEquals(listOf("cards", "group:WORLD", "group:TECHNOLOGY", "more"), keys(base(5, six)))
        assertEquals(listOf("cards", "all"), keys(base(4, six)))
    }

    @Test fun anArticleFollowsItsListAndPushesLaterPanesRight() {
        val b = base(5)
        val l = Panes.layout(5, b, "group:WORLD", "Story")
        assertEquals(listOf("cards", "group:WORLD", "article"), keys(l.shown))
        assertEquals(0, l.hiddenLeft); assertEquals(2, l.hiddenRight)
    }

    @Test fun overCapacityTheFirstPanesHideLeftAndTabsShiftTheRow() {
        val b = base(5)
        val l = Panes.layout(3, b, "group:SCIENCE", "Story")
        assertEquals(listOf("group:TECHNOLOGY", "group:SCIENCE", "article"), keys(l.shown))
        assertEquals(2, l.hiddenLeft); assertEquals(0, l.hiddenRight)
        val left = Panes.layout(3, b, "group:SCIENCE", "Story", shift = -2)
        assertEquals(listOf("cards", "group:WORLD", "group:TECHNOLOGY"), keys(left.shown))
        assertEquals(0, left.hiddenLeft); assertEquals(2, left.hiddenRight)
        // past either end it stops
        assertEquals(left, Panes.layout(3, b, "group:SCIENCE", "Story", shift = -9))
    }

    @Test fun nothingOpenShowsTheBase() {
        val l = Panes.layout(3, base(3), null, null)
        assertEquals(listOf("cards", "all"), keys(l.shown)); assertEquals(0, l.hiddenRight)
    }

    @Test fun widthsFillTheRowAndKeepWhatTheUserSet() {
        val shown = listOf(Panes.Pane("cards", "", Panes.Kind.CARDS), Panes.Pane("all", "", Panes.Kind.LIST), Panes.Pane("article", "", Panes.Kind.ARTICLE))
        val w = Panes.widths(shown, 1240, 1f, emptyMap())
        assertEquals(240, w[0]); assertEquals(1240.0, w.sum().toDouble(), 2.0)
        assertEquals(true, w[2] > w[1])
        val set = Panes.widths(shown, 1240, 2f, mapOf("all" to 300))
        assertEquals(listOf(480, 600), set.take(2))
        assertEquals(360, Panes.widths(shown, 100, 2f, emptyMap())[1])   // never under the minimum
    }
}

class GroupingTest {
    private fun story(topic: String, origin: com.bompotis.etesian.glance.news.Origin, n: Int) = com.bompotis.etesian.glance.news.Story(
        com.bompotis.etesian.glance.news.Article("t$n", "s", "l$n", 0, topic, origin = origin), emptyList(), 0.0,
        com.bompotis.etesian.glance.news.Section.TOP)
    private val g = com.bompotis.etesian.glance.news.Origin.GOOGLE
    private val y = com.bompotis.etesian.glance.news.Origin.YAHOO
    private val stories = listOf(story("", y, 0), story("WORLD", g, 1), story("BUSINESS", g, 2), story("WORLD", g, 3))

    @Test fun byCategoryWithTopiclessLast() {
        assertEquals(listOf("WORLD", "BUSINESS", "OTHER"), Grouping.groups(stories, false) { it }.map { it.key })
        assertEquals(listOf("YAHOO", "GOOGLE"), Grouping.groups(stories, true) { it }.map { it.key })
    }

    @Test fun moreNewsHoldsGroupsWithoutAPane() {
        val more = Grouping.of(stories, Panes.MORE, false, listOf("group:WORLD", Panes.MORE))
        assertEquals(listOf("l0", "l2"), more.map { it.lead.link })
        assertEquals(listOf("l1", "l3"), Grouping.of(stories, "group:WORLD", false).map { it.lead.link })
        assertEquals(4, Grouping.of(stories, Panes.ALL, false).size)
    }
}
