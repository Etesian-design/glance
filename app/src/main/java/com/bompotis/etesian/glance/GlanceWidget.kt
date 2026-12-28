package com.bompotis.etesian.glance

import android.content.Context
import android.content.Intent
import com.bompotis.etesian.glance.news.NewsStore
import com.bompotis.etesian.glance.search.Open
import com.bompotis.etesian.widgets.EtesianWidget

/** The home screen's widget: the search line, and under it the stories Glance opens with. Made low, it is the search alone. */
class GlanceWidget : EtesianWidget() {
    override val job = 4 // beside NewsJob's and SummaryJob's

    override fun content(ctx: Context): Content {
        val stories = NewsStore.stories(ctx).take(STORIES)
        val pictures = stories.map { s -> s.image.takeIf { it.startsWith("https://") }.orEmpty() }
        // A widget can't wait for the network: it is there at once, and again when its pictures are.
        Images.fetch(pictures.filter { it.isNotEmpty() }) { update(ctx, GlanceWidget::class.java) }
        return Content(
            title = ctx.getString(R.string.news),
            empty = ctx.getString(R.string.widget_none),
            items = stories.mapIndexed { i, s ->
                val a = s.lead
                val open = Open.article(ctx, a.link)
                Item(a.title, if (a.time > 0) "${a.source} \u00b7 ${time(ctx, a.time)}" else a.source,
                    Intent().setData(open.data).putExtras(open), Images.cached(pictures[i])?.let { squircle(ctx, it, 48) })
            },
            open = Intent(ctx, MainActivity::class.java),
            item = Intent(ctx, Open::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
            search = Search(ctx.getString(R.string.search_hint), R.drawable.ic_search,
                Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_FOCUS_SEARCH, true)))
    }

    private companion object { const val STORIES = 12 }
}
