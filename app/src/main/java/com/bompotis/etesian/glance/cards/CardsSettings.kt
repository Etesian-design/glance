package com.bompotis.etesian.glance.cards

import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.bompotis.etesian.glance.R
import java.util.concurrent.Executors

/** Glance settings → Cards: what is followed (tap: move or remove), and adding a team, a stock or a rate. */
object CardsSettings {
    private val io = Executors.newSingleThreadExecutor()

    fun build(f: PreferenceFragmentCompat, cat: PreferenceCategory) {
        val ctx = f.requireContext()
        cat.removeAll()
        val list = CardsStore.follows(ctx)
        if (list.isEmpty()) cat.addPreference(Preference(ctx).apply { title = ctx.getString(R.string.cards_none); isSelectable = false })
        list.forEachIndexed { i, fo ->
            cat.addPreference(Preference(ctx).apply {
                key = "card_${fo.key}"; title = fo.name.substringBefore(" · "); summary = when (fo.kind) {
                    CardKind.TEAM -> fo.name.substringAfter(" · ", fo.sport.replaceFirstChar { it.uppercase() })
                    CardKind.STOCK -> fo.id; CardKind.FX -> fo.id.replace("/", " → ") }
                setOnPreferenceClickListener {
                    val acts = listOfNotNull(R.string.move_up.takeIf { i > 0 }, R.string.move_down.takeIf { i < list.size - 1 }, R.string.remove)
                    AlertDialog.Builder(ctx).setTitle(title).setItems(acts.map { ctx.getString(it) }.toTypedArray()) { _, w ->
                        val l = list.toMutableList()
                        when (acts[w]) {
                            R.string.move_up -> java.util.Collections.swap(l, i, i - 1)
                            R.string.move_down -> java.util.Collections.swap(l, i, i + 1)
                            else -> l.removeAt(i)
                        }
                        CardsStore.setFollows(ctx, l); build(f, cat)
                    }.show(); true
                }
            })
        }
        fun adder(title: Int, sum: Int, go: () -> Unit) = cat.addPreference(Preference(ctx).apply {
            this.title = ctx.getString(title); summary = ctx.getString(sum); setOnPreferenceClickListener { go(); true } })
        adder(R.string.add_team, R.string.add_team_summary) { find(f, cat, R.string.add_team) { Sports.searchAll(it) } }
        adder(R.string.add_stock, R.string.add_stock_summary) { find(f, cat, R.string.add_stock) { Markets.search(it) } }
        adder(R.string.add_fx, R.string.add_fx_summary) {
            val cur = Markets.CURRENCIES.toTypedArray()
            AlertDialog.Builder(ctx).setTitle(R.string.from_currency).setItems(cur) { _, a ->
                AlertDialog.Builder(ctx).setTitle(R.string.to_currency).setItems(cur.filter { it != cur[a] }.toTypedArray()) { d, b ->
                    val to = cur.filter { it != cur[a] }[b]
                    CardsStore.add(ctx, Follow(CardKind.FX, "${cur[a]}/$to", "${cur[a]} → $to")); build(f, cat)
                }.show()
            }.show()
        }
    }

    /** A search box, then what it found to pick from. */
    private fun find(f: PreferenceFragmentCompat, cat: PreferenceCategory, title: Int, search: (String) -> List<Follow>) {
        val ctx = f.requireContext()
        val box = EditText(ctx).apply { isSingleLine = true; contentDescription = "cards:query" }
        AlertDialog.Builder(ctx).setTitle(title).setView(box).setPositiveButton(R.string.find) { _, _ ->
            val q = box.text.toString().trim(); if (q.isEmpty()) return@setPositiveButton
            val wait = AlertDialog.Builder(ctx).setMessage(R.string.finding).show()
            io.execute {
                val found = runCatching { search(q) }.getOrDefault(emptyList())
                f.activity?.runOnUiThread {
                    wait.dismiss()
                    if (found.isEmpty()) AlertDialog.Builder(ctx).setMessage(R.string.nothing_found).show()
                    else AlertDialog.Builder(ctx).setTitle(title).setItems(found.map { it.name }.toTypedArray()) { _, w ->
                        CardsStore.add(ctx, found[w]); if (f.isAdded) build(f, cat)
                    }.show()
                }
            }
        }.show()
    }
}
