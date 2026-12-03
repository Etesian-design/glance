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
        // an index, a coin or a commodity by its name, a company by its symbol
        val name = f.name.substringBefore(" · ")
        val short = if (Regex("[\\^=]|-USD$").containsMatchIn(f.id) && name.length <= 14) name else f.id.removePrefix("^")
        return Card(f.key, CardKind.STOCK, short, num(price), "$sign${String.format(Locale.US, "%.2f", kotlin.math.abs(pct))}%",
            trend = ch.compareTo(0.0).coerceIn(-1, 1), time = m.optLong("regularMarketTime") * 1000)
    }

    /** A price over time: [range] one of [STOCK_RANGES]; the figures under it. */
    fun history(f: Follow, range: String): Detail {
        val (r, i) = STOCK_RANGES.getValue(range)
        return parseHistory(Net.text("https://query1.finance.yahoo.com/v8/finance/chart/" + URLEncoder.encode(f.id, "UTF-8") + "?range=$r&interval=$i").first)
    }
    val STOCK_RANGES = linkedMapOf("1D" to ("1d" to "5m"), "5D" to ("5d" to "30m"), "1M" to ("1mo" to "1d"), "6M" to ("6mo" to "1d"),
        "1Y" to ("1y" to "1d"), "5Y" to ("5y" to "1wk"))

    fun parseHistory(body: String): Detail {
        val o = JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val m = o.getJSONObject("meta")
        val t = o.optJSONArray("timestamp") ?: org.json.JSONArray()
        val c = o.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)?.optJSONArray("close") ?: org.json.JSONArray()
        val pts = (0 until minOf(t.length(), c.length())).filter { !c.isNull(it) }.map { t.getLong(it) * 1000 to c.getDouble(it) }
        fun fig(k: String) = m.optDouble(k).takeIf { !it.isNaN() }?.let { num(it) }
        return Detail(points = pts, figures = listOfNotNull(
            fig("regularMarketDayLow")?.let { lo -> fig("regularMarketDayHigh")?.let { "Today" to "$lo – $it" } },
            fig("fiftyTwoWeekLow")?.let { lo -> fig("fiftyTwoWeekHigh")?.let { "52 weeks" to "$lo – $it" } },
            m.optLong("regularMarketVolume").takeIf { it > 0 }?.let { "Volume" to String.format(Locale.US, "%,d", it) },
            m.optString("fullExchangeName").takeIf { it.isNotEmpty() }?.let { "Exchange" to it },
            m.optString("currency").takeIf { it.isNotEmpty() }?.let { "Currency" to it }))
    }

    val FX_RANGES = linkedMapOf("1M" to 31L, "3M" to 92L, "1Y" to 366L, "5Y" to 1827L)
    fun rates(f: Follow, range: String): Detail {
        val (from, to) = f.id.split("/")
        return parseRates(f, Net.text("https://api.frankfurter.dev/v1/${java.time.LocalDate.now().minusDays(FX_RANGES.getValue(range))}..?base=$from&symbols=$to").first)
    }
    fun parseRates(f: Follow, body: String): Detail {
        val to = f.id.substringAfter("/")
        val r = JSONObject(body).getJSONObject("rates")
        val pts = r.keys().asSequence().sorted().map { java.time.LocalDate.parse(it).toEpochDay() * 86_400_000L to r.getJSONObject(it).getDouble(to) }.toList()
        return Detail(points = pts, figures = if (pts.isEmpty()) emptyList() else listOf(
            "Lowest" to num(pts.minOf { it.second }, 4), "Highest" to num(pts.maxOf { it.second }, 4), "Average" to num(pts.map { it.second }.average(), 4)))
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
        return Card(f.key, CardKind.FX, "$from - $to", num(now, 4), "$sign${String.format(Locale.US, "%.2f", kotlin.math.abs(pct))}%",
            trend = ch.compareTo(0.0).coerceIn(-1, 1), left = Nations.flag(from.take(2)), right = Nations.flag(to.take(2)))
    }

    /** 12,345 · 351.38 · 4.125; [places] fixed when given (rates). */
    fun num(v: Double, places: Int? = null): String = when {
        places != null -> String.format(Locale.US, "%.${places}f", v)
        v >= 10_000 -> String.format(Locale.US, "%,.0f", v)
        v >= 10 -> String.format(Locale.US, "%.2f", v)
        else -> String.format(Locale.US, "%.3f", v)
    }
}
