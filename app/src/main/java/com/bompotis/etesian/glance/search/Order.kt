package com.bompotis.etesian.glance.search

/** The order of the search's sections: the user's own, where they chose one (Settings → Order and look). */
object Order {
    /** As the settings list them, and where a section the user's order does not know yet goes. Feeds stand with News. */
    val ALL: List<Kind> = Kind.entries - Kind.FEED

    /** [stored] with every section in it: one that came with a later Glance takes its place after the one it follows in [ALL]. */
    fun <T> complete(stored: List<T>, all: List<T>): List<T> {
        val out = stored.filter { it in all }.distinct().toMutableList()
        all.forEachIndexed { i, k ->
            if (k !in out) out.add(all.subList(0, i).lastOrNull { it in out }?.let { out.indexOf(it) + 1 } ?: 0, k)
        }
        return out
    }

    fun parse(stored: String): List<Kind> = complete(stored.split(',').mapNotNull { n -> ALL.firstOrNull { it.name == n } }, ALL)

    fun place(order: List<Kind>, kind: Kind) = order.indexOf(if (kind == Kind.FEED) Kind.NEWS else kind)
}
