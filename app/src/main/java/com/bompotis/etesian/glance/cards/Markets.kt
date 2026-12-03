package com.bompotis.etesian.glance.cards

import com.bompotis.etesian.glance.news.Net
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/** Stocks and indices from Yahoo Finance's public chart API, and exchange rates from the ECB (Frankfurter); no keys. */
object Markets {
    fun search(q: String): List<Follow> = parseSearch(Net.text(
        "https://query1.finance.yahoo.com/v1/finance/search?quotesCount=10&newsCount=0&q=" + URLEncoder.encode(q, "UTF-8")).first)

    fun parseSearch(body: String): List<Follow> {
        val a = JSONObject(body).optJSONArray("quotes") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("quoteType") in setOf("EQUITY", "INDEX", "ETF", "MUTUALFUND", "CRYPTOCURRENCY", "FUTURE") }
            .map { q -> Follow(CardKind.STOCK, q.getString("symbol"), q.optString("longname").ifEmpty { q.optString("shortname") }
                .ifEmpty { q.getString("symbol") }.replace(Regex("\\s+"), " ").trim() + " · " + q.optString("exchDisp")) }
    }

    fun stock(f: Follow): Card = parseChart(f, Net.text("https://query1.finance.yahoo.com/v8/finance/chart/" +
        URLEncoder.encode(f.id, "UTF-8") + "?range=1d&interval=1d").first)

    /** "AAPL" over "351.38" over "+0.19 (0.05%)". */
    fun parseChart(f: Follow, body: String): Card {
        val m = JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
        val price = m.getDouble("regularMarketPrice")
        val prev = m.optDouble("chartPreviousClose", m.optDouble("previousClose", price))
        val ch = price - prev; val pct = if (prev != 0.0) ch / prev * 100 else 0.0
        val sign = if (ch > 0) "+" else if (ch < 0) "−" else ""
        return Card(f.key, CardKind.STOCK, f.id, num(price), "$sign${num(kotlin.math.abs(ch), 2)} ($sign${String.format(Locale.US, "%.2f", kotlin.math.abs(pct))}%)",
            trend = ch.compareTo(0.0).coerceIn(-1, 1), link = "https://finance.yahoo.com/quote/" + URLEncoder.encode(f.id, "UTF-8"),
            time = m.optLong("regularMarketTime") * 1000)
    }

    /** The currencies the ECB publishes. */
    val CURRENCIES = listOf("EUR", "USD", "GBP", "JPY", "CHF", "AUD", "CAD", "CNY", "SEK", "NOK", "DKK", "PLN", "CZK",
        "HUF", "RON", "BGN", "TRY", "ISK", "INR", "BRL", "MXN", "ZAR", "KRW", "SGD", "HKD", "NZD", "ILS", "THB", "IDR", "MYR", "PHP")

    fun fx(f: Follow): Card {
        val (from, to) = f.id.split("/")
        return parseFx(f, Net.text("https://api.frankfurter.dev/v1/${java.time.LocalDate.now().minusDays(7)}..?base=$from&symbols=$to").first)
    }

    /** A week of ECB rates: "EUR → USD" over "1.0856" over the change since the day before. */
    fun parseFx(f: Follow, body: String): Card {
        val (from, to) = f.id.split("/")
        val rates = JSONObject(body).getJSONObject("rates")
        val days = rates.keys().asSequence().sorted().toList()
        val now = rates.getJSONObject(days.last()).getDouble(to)
        val before = if (days.size > 1) rates.getJSONObject(days[days.size - 2]).getDouble(to) else now
        val ch = now - before; val pct = if (before != 0.0) ch / before * 100 else 0.0
        val sign = if (ch > 0) "+" else if (ch < 0) "−" else ""
        return Card(f.key, CardKind.FX, "$from → $to", num(now, 4), "$sign${String.format(Locale.US, "%.2f", kotlin.math.abs(pct))}% · ECB",
            trend = ch.compareTo(0.0).coerceIn(-1, 1), link = "https://www.xe.com/currencyconverter/convert/?Amount=1&From=$from&To=$to")
    }

    /** 12,345 · 351.38 · 4.125; [places] fixed when given (rates). */
    fun num(v: Double, places: Int? = null): String = when {
        places != null -> String.format(Locale.US, "%.${places}f", v)
        v >= 10_000 -> String.format(Locale.US, "%,.0f", v)
        v >= 10 -> String.format(Locale.US, "%.2f", v)
        else -> String.format(Locale.US, "%.3f", v)
    }
}
