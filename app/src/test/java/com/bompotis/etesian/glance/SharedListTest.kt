package com.bompotis.etesian.glance

import com.bompotis.etesian.glance.news.Article
import com.bompotis.etesian.glance.news.FeedsList
import com.bompotis.etesian.glance.news.Interests
import com.bompotis.etesian.glance.news.Origin
import com.bompotis.etesian.glance.news.SharedList
import com.bompotis.etesian.glance.news.Subscription
import com.bompotis.etesian.glance.news.Subscriptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Glance's web feeds and the Feeds app's list, as one. */
class SharedListTest {
    private fun own(u: String, offline: Boolean = false, shared: Boolean = false) = Subscription(u, "Title $u", offline, own = true, shared = shared)
    private fun list(vararg urls: String, editable: Boolean = true, account: Boolean = false) =
        FeedsList(urls.map { Subscription(it, "Feeds $it", own = false) }, editable, account)
    private fun List<Subscription>.urls() = map { it.url }

    @Test fun aListFromBeforeIsAllOwn() {
        val s = Subscriptions.fromJson("""[{"url":"a","title":"A","offline":true}]""").single()
        assertEquals(Subscription("a", "A", offline = true, own = true, shared = false), s)
        assertEquals(listOf(s), Subscriptions.fromJson(Subscriptions.toJson(listOf(s))))
    }

    @Test fun ownFeedsMoveOnceAndAreThenShared() {
        val mine = listOf(own("a"), own("b"))
        assertEquals(listOf("a"), SharedList.toMove(mine, list("b", "c")).urls())
        val kept = SharedList.settle(mine, list("a", "b", "c"))
        assertTrue(kept.all { it.shared })
        assertEquals(emptyList<Subscription>(), SharedList.toMove(kept, list("a", "b", "c")))
    }

    @Test fun nothingMovesToAnAccountOrAShare() {
        val mine = listOf(own("a"))
        assertTrue(SharedList.toMove(mine, list("b", account = true)).isEmpty())
        assertTrue(SharedList.toMove(mine, list("b", editable = false, account = true)).isEmpty())
        // It is still followed, by Glance.
        assertEquals(listOf("b", "a"), SharedList.shown(mine, list("b", account = true)).urls())
        assertEquals(listOf("a"), SharedList.toFetch(mine, list("b", account = true), setOf("b")).urls())
    }

    @Test fun removedInFeedsIsRemovedHere() {
        assertEquals(listOf("b"), SharedList.settle(listOf(own("a", shared = true), own("b", shared = true)), list("b")).urls())
    }

    @Test fun signingInToAnAccountLosesNothing() {
        val mine = listOf(own("a", offline = true, shared = true))
        assertEquals(mine, SharedList.settle(mine, list("x", account = true)))
    }

    @Test fun withoutFeedsTheyAreGlancesAgainAndGoBackLater() {
        val mine = listOf(own("a", shared = true), Subscription("c", "C", offline = true, own = false))
        val apart = SharedList.apart(mine)
        assertEquals(listOf("a"), SharedList.shown(apart, null).urls())
        assertEquals(listOf("a"), SharedList.toFetch(apart, null, emptySet()).urls())
        // Feeds installed again, empty: the feed moves back instead of being taken for removed.
        assertEquals(listOf("a"), SharedList.toMove(apart, list()).urls())
        assertEquals(listOf("a"), SharedList.settle(apart, list()).urls())
    }

    @Test fun offlineReadingIsKeptForAFeedOfFeedsToo() {
        val mine = listOf(Subscription("c", "C", offline = true, own = false), Subscription("d", "D", offline = false, own = false))
        val kept = SharedList.settle(mine, list("c", "d"))
        assertEquals(listOf("c"), kept.urls()) // only what says something is kept
        val shown = SharedList.shown(kept, list("c", "d"))
        assertEquals(listOf(true, false), shown.map { it.offline })
        assertEquals(listOf("Feeds c", "Feeds d"), shown.map { it.title })
    }

    @Test fun glanceFetchesOnlyWhatFeedsHasNoPostsOf() {
        val mine = listOf(own("a", shared = true), own("b", shared = true), Subscription("c", "C", offline = true, own = false))
        assertEquals(listOf("b"), SharedList.toFetch(mine, list("a", "b", "c"), setOf("a")).urls())
    }

    @Test fun aFeedsPostCountsAsItsFeedElseAsTheApp() {
        val i = Interests().apply { priorities = mapOf("FEEDS" to -1, "feed:a" to 1) }
        fun post(feed: String, ref: String) = Article("t", "s", "l", 0L, origin = Origin.FEEDS, feed = feed, ref = ref)
        assertEquals(1, i.priority(post("a", "1")))
        assertEquals(-1, i.priority(post("b", "1")))
        assertEquals(0, i.priority(post("b", ""))) // Glance's own feed: the Feeds app's priority is not its
    }
}
