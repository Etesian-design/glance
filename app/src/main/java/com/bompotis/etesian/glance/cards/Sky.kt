package com.bompotis.etesian.glance.cards

import com.bompotis.etesian.glance.news.Net
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** Weather (Open-Meteo, no key), and the sun and the moon, worked out on the phone (no network). */
object Sky {
    // ── Places ──
    fun places(q: String, kind: CardKind): List<Follow> = parsePlaces(Net.text("https://geocoding-api.open-meteo.com/v1/search?count=10&language=" +
        Locale.getDefault().language + "&name=" + URLEncoder.encode(q, "UTF-8")).first, kind)
    fun parsePlaces(body: String, kind: CardKind): List<Follow> {
        val a = JSONObject(body).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { p ->
            Follow(kind, String.format(Locale.US, "%.3f,%.3f", p.getDouble("latitude"), p.getDouble("longitude")),
                p.optString("name") + " · " + listOf(p.optString("admin1"), p.optString("country")).filter { it.isNotEmpty() }.distinct().joinToString(", "),
                p.optString("timezone"), country = p.optString("country_code"))
        }
    }
    private fun place(f: Follow) = if (f.id == EtesianPlace.ID) EtesianPlace.last?.name ?: f.name.substringBefore(" · ") else f.name.substringBefore(" · ")
    private fun zone(f: Follow): ZoneId = runCatching { ZoneId.of(f.sport) }.getOrDefault(ZoneId.systemDefault())
    private fun at(f: Follow) = if (f.id == EtesianPlace.ID) EtesianPlace.last!!.let { listOf(it.lat, it.lon) } else f.id.split(",").map { it.toDouble() }
    private fun hm(t: Long, z: ZoneId) = DateTimeFormatter.ofPattern("HH:mm").withZone(z).format(Instant.ofEpochMilli(t))

    // ── Weather ──
    /** Android keeps the Regional preferences unit as the locale's "mu" extension; without one, the region's usual unit. */
    internal fun fahrenheit(l: Locale): Boolean = when (l.getUnicodeLocaleType("mu")) {
        "fahrenhe" -> true
        "celsius", "kelvin" -> false
        else -> l.country in setOf("US", "BS", "BZ", "KY", "PR", "PW", "LR", "FM", "MH")
    }

    private fun forecast(f: Follow): String {
        val (lat, lon) = at(f)
        // The unit the phone asks for (Settings > System > Languages > Regional preferences; else the region's usual one),
        // never the place's: a US phone looking at Athens still reads Fahrenheit, a phone set to Celsius never does.
        val fahrenheit = fahrenheit(Locale.getDefault(Locale.Category.FORMAT))
        val us = (if (fahrenheit) "&temperature_unit=fahrenheit" else "") +
            (if (Locale.getDefault().country == "US") "&wind_speed_unit=mph" else "")
        return Net.text("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&timezone=auto&forecast_days=7" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max$us").first
    }
    fun weather(f: Follow) = parseWeather(f, forecast(f))
    fun parseWeather(f: Follow, body: String): Card {
        val o = JSONObject(body); val c = o.getJSONObject("current"); val d = o.getJSONObject("daily")
        return Card(f.key, CardKind.WEATHER, place(f), "${c.getDouble("temperature_2m").roundToInt()}°",
            "${d.getJSONArray("temperature_2m_max").getDouble(0).roundToInt()}°/${d.getJSONArray("temperature_2m_min").getDouble(0).roundToInt()}°",
            left = sign(c.getInt("weather_code"), c.optInt("is_day", 1) == 1))
    }
    fun weatherPage(f: Follow) = parseWeatherPage(forecast(f))
    fun parseWeatherPage(body: String): Detail {
        val o = JSONObject(body); val c = o.getJSONObject("current"); val d = o.getJSONObject("daily"); val u = o.optJSONObject("current_units")
        val days = d.getJSONArray("time")
        return Detail(figures = listOf("Now" to words(c.getInt("weather_code")), "Feels like" to "${c.getDouble("apparent_temperature").roundToInt()}°",
            "Humidity" to "${c.optInt("relative_humidity_2m")}%", "Wind" to "${c.getDouble("wind_speed_10m").roundToInt()} ${u?.optString("wind_speed_10m").orEmpty()}".trim(), "The week" to "") +
            (0 until days.length()).map { i ->
                val code = d.getJSONArray("weather_code").getInt(i)
                val rain = d.optJSONArray("precipitation_probability_max")?.optInt(i) ?: 0
                val day = LocalDate.parse(days.getString(i)).format(DateTimeFormatter.ofPattern("EEE d MMM"))
                "${sign(code, true)}  $day" to (if (rain > 0) "\uD83D\uDCA7 $rain%   " else "") +
                    "${d.getJSONArray("temperature_2m_max").getDouble(i).roundToInt()}° / ${d.getJSONArray("temperature_2m_min").getDouble(i).roundToInt()}°"
            })
    }
    /** The WMO weather code as an emoji, and in words. */
    fun sign(code: Int, day: Boolean) = when (code) {
        0, 1 -> if (day) "\u2600\uFE0F" else "\uD83C\uDF19"; 2 -> if (day) "\u26C5" else "\u2601\uFE0F"; 3 -> "\u2601\uFE0F"
        45, 48 -> "\uD83C\uDF2B\uFE0F"; 71, 73, 75, 77, 85, 86 -> "\uD83C\uDF28\uFE0F"; 95, 96, 99 -> "\u26C8\uFE0F"
        in 51..82 -> "\uD83C\uDF27\uFE0F"; else -> "\u2601\uFE0F"
    }
    fun words(code: Int) = when (code) {
        0 -> "Clear"; 1 -> "Mostly clear"; 2 -> "Partly cloudy"; 3 -> "Cloudy"; 45, 48 -> "Fog"; 51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 66 -> "Rain"; 65, 67 -> "Heavy rain"; 71, 73, 77, 85 -> "Snow"; 75, 86 -> "Heavy snow"; 80, 81, 82 -> "Showers"; 95, 96, 99 -> "Thunderstorm"; else -> "Cloudy"
    }

    // ── The sun (the Almanac's algorithm: within a minute or two) ──
    /** Sunrise ([rise]) or sunset on a day, or null where the sun doesn't (polar day or night). */
    fun sun(lat: Double, lon: Double, day: LocalDate, rise: Boolean): Long? {
        fun rad(x: Double) = x * PI / 180
        fun deg(x: Double) = x * 180 / PI
        fun norm(x: Double, m: Double) = x - m * floor(x / m)
        val hour = lon / 15
        val t = day.dayOfYear + ((if (rise) 6.0 else 18.0) - hour) / 24
        val m = 0.9856 * t - 3.289
        val l = norm(m + 1.916 * sin(rad(m)) + 0.020 * sin(rad(2 * m)) + 282.634, 360.0)
        var ra = norm(deg(kotlin.math.atan(0.91764 * tan(rad(l)))), 360.0)
        ra = (ra + floor(l / 90) * 90 - floor(ra / 90) * 90) / 15
        val sd = 0.39782 * sin(rad(l)); val cd = cos(kotlin.math.asin(sd))
        val h = (cos(rad(90.833)) - sd * sin(rad(lat))) / (cd * cos(rad(lat)))
        if (h > 1 || h < -1) return null
        val ha = (if (rise) 360 - deg(acos(h)) else deg(acos(h))) / 15
        val local = ha + ra - 0.06571 * t - 6.622
        // the hour of the place's own solar day, so a place far from Greenwich keeps its date
        val solar = norm(local, 24.0)
        return day.toEpochDay() * 86_400_000L + ((solar - hour) * 3_600_000).toLong()
    }
    fun sunCard(f: Follow, now: Long): Card {
        val (lat, lon) = at(f); val z = zone(f)
        val today = Instant.ofEpochMilli(now).atZone(z).toLocalDate()
        val next = (0L..1L).flatMap { d -> listOf(true, false).mapNotNull { r -> sun(lat, lon, today.plusDays(d), r)?.let { it to r } } }
            .filter { it.first > now }.minByOrNull { it.first }
            ?: return Card(f.key, CardKind.SUN, place(f), "–", "", left = "\u2600\uFE0F")
        return Card(f.key, CardKind.SUN, if (next.second) "Sunrise" else "Sunset", hm(next.first, z), place(f), left = if (next.second) "\uD83C\uDF05" else "\uD83C\uDF07", time = next.first)
    }
    fun sunPage(f: Follow, now: Long): Detail {
        val (lat, lon) = at(f); val z = zone(f); val today = Instant.ofEpochMilli(now).atZone(z).toLocalDate()
        fun both(d: LocalDate) = sun(lat, lon, d, true) to sun(lat, lon, d, false)
        fun length(p: Pair<Long?, Long?>) = if (p.first == null || p.second == null) null else p.second!! - p.first!!
        val a = both(today); val len = length(a)
        val change = length(both(today.plusDays(1)))?.let { b -> len?.let { (b - it) / 1000 } }
        return Detail(figures = listOfNotNull(a.first?.let { "\uD83C\uDF05  Sunrise" to hm(it, z) }, a.second?.let { "\uD83C\uDF07  Sunset" to hm(it, z) },
            len?.let { "Daylight" to "${it / 3_600_000} h ${it / 60_000 % 60} min" },
            change?.let { "Tomorrow" to (if (it >= 0) "+" else "−") + "${kotlin.math.abs(it) / 60} min ${kotlin.math.abs(it) % 60} s" }, "The week" to "") +
            (1L..7L).map { today.plusDays(it) }.map { d -> val p = both(d)
                d.format(DateTimeFormatter.ofPattern("EEE d MMM")) to "${p.first?.let { hm(it, z) } ?: "–"}  –  ${p.second?.let { hm(it, z) } ?: "–"}" })
    }

    // ── The moon (Meeus, the main terms: within a few minutes) ──
    private val EMOJI = listOf("\uD83C\uDF11", "\uD83C\uDF12", "\uD83C\uDF13", "\uD83C\uDF14", "\uD83C\uDF15", "\uD83C\uDF16", "\uD83C\uDF17", "\uD83C\uDF18")
    private val NAMES = listOf("New moon", "Waxing crescent", "First quarter", "Waxing gibbous", "Full moon", "Waning gibbous", "Last quarter", "Waning crescent")
    /** The time of the phase [k] lunations after January 2000's new moon; a fraction of .25, .5 or .75 is a quarter, full or last. */
    fun phase(k: Double): Long {
        val t = k / 1236.85
        fun s(x: Double) = sin(x * PI / 180)
        val e = 1 - 0.002516 * t
        val m = 2.5534 + 29.10535670 * k; val mp = 201.5643 + 385.81693528 * k + 0.0107582 * t * t; val f = 160.7108 + 390.67050284 * k - 0.0016118 * t * t
        val om = 124.7746 - 1.56375588 * k
        val q = ((k - floor(k)) * 4).roundToInt()
        var c = when (q) {
            0 -> -0.40720 * s(mp) + 0.17241 * e * s(m) + 0.01608 * s(2 * mp) + 0.01039 * s(2 * f) + 0.00739 * e * s(mp - m) - 0.00514 * e * s(mp + m) + 0.00208 * e * e * s(2 * m)
            2 -> -0.40614 * s(mp) + 0.17302 * e * s(m) + 0.01614 * s(2 * mp) + 0.01043 * s(2 * f) + 0.00734 * e * s(mp - m) - 0.00515 * e * s(mp + m) + 0.00209 * e * e * s(2 * m)
            else -> -0.62801 * s(mp) + 0.17172 * e * s(m) - 0.01183 * e * s(mp + m) + 0.00862 * s(2 * mp) + 0.00804 * s(2 * f) + 0.00454 * e * s(mp - m) + 0.00204 * e * e * s(2 * m)
        }
        if (q == 1 || q == 3) { val w = 0.00306 - 0.00038 * e * cos(m * PI / 180) + 0.00026 * cos(mp * PI / 180); c += if (q == 1) w else -w }
        c -= 0.00017 * s(om)
        val jde = 2451550.09766 + 29.530588861 * k + 0.00015437 * t * t + c
        return ((jde - 2440587.5) * 86_400_000.0).toLong() - 69_000L   // dynamical time to UTC
    }
    /** Phases after [now], as time to quarter (0 new, 2 full). */
    fun phases(now: Long, n: Int): List<Pair<Long, Int>> {
        var i = floor(((now / 86_400_000.0 + 2440587.5) - 2451550.1) / 29.530588861 * 4).toInt() - 4
        val out = ArrayList<Pair<Long, Int>>()
        while (out.size < n) { val t = phase(i / 4.0); if (t > now) out += t to Math.floorMod(i, 4); i++ }
        return out
    }
    /** How far round: 0 new, 0.5 full. */
    fun age(now: Long): Double {
        val n = phases(now, 1).first(); val last = phases(now - 9 * 86_400_000L, 4).last { it.first <= now }
        return ((last.second + (now - last.first).toDouble() / (n.first - last.first)) / 4) % 1.0
    }
    private fun octant(now: Long) = Math.floorMod((age(now) * 8).roundToInt(), 8)
    fun moonCard(f: Follow, now: Long): Card {
        val full = phases(now - 12 * 3_600_000L, 8).first { it.second == 2 }.first
        val z = ZoneId.systemDefault()
        val days = Instant.ofEpochMilli(full).atZone(z).toLocalDate().toEpochDay() - Instant.ofEpochMilli(now).atZone(z).toLocalDate().toEpochDay()
        return Card(f.key, CardKind.MOON, "Full moon", when { days <= 0L -> "Today"; days == 1L -> "Tomorrow"; else -> "In $days days" },
            SimpleDateFormat("d MMM", Locale.getDefault()).format(full), left = EMOJI[octant(now)], time = full)
    }
    fun moonPage(now: Long): Detail {
        val o = octant(now); val lit = ((1 - cos(age(now) * 2 * PI)) / 2 * 100).roundToInt()
        return Detail(figures = listOf("Tonight" to "${EMOJI[o]} ${NAMES[o]}", "Lit" to "$lit%", "Next phases" to "") +
            phases(now, 8).map { (t, q) -> "${EMOJI[q * 2]}  ${NAMES[q * 2]}" to SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(t) })
    }
}
