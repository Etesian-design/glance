package com.bompotis.etesian.glance

import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.Follow
import com.bompotis.etesian.glance.cards.Sky
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class SkyTest {
    private fun near(want: String, got: Long, minutes: Int) =
        assertTrue("$want, got ${Instant.ofEpochMilli(got)}", kotlin.math.abs(Instant.parse(want).toEpochMilli() - got) <= minutes * 60_000L)

    @Test fun sunTimes() {
        // London, summer solstice 2024: 03:43 and 20:21 UTC; Sydney and Los Angeles keep their own dates
        near("2024-06-20T03:43:00Z", Sky.sun(51.507, -0.128, LocalDate.of(2024, 6, 20), true)!!, 3)
        near("2024-06-20T20:21:00Z", Sky.sun(51.507, -0.128, LocalDate.of(2024, 6, 20), false)!!, 3)
        near("2024-06-21T00:07:00Z", Sky.sun(34.052, -118.244, LocalDate.of(2024, 6, 20), false)!! - 3_600_000L * 3, 5)
        near("2024-06-19T21:00:00Z", Sky.sun(-33.869, 151.209, LocalDate.of(2024, 6, 20), true)!!, 4)
        assertNull(Sky.sun(69.65, 18.96, LocalDate.of(2024, 6, 20), false))
    }

    @Test fun moonPhases() {
        val now = Instant.parse("2024-04-01T00:00:00Z").toEpochMilli()
        val p = Sky.phases(now, 4)
        assertEquals(listOf(3, 0, 1, 2), p.map { it.second })
        near("2024-04-02T03:15:00Z", p[0].first, 10); near("2024-04-08T18:21:00Z", p[1].first, 10)
        near("2024-04-15T19:13:00Z", p[2].first, 10); near("2024-04-23T23:49:00Z", p[3].first, 10)
        assertTrue(Sky.age(p[3].first + 1000) in 0.49..0.51)
        assertEquals("Full moon", Sky.moonCard(Follow(CardKind.MOON, "moon", "Moon"), now).title)
    }

    @Test fun weatherAndPlaces() {
        val f = Sky.parsePlaces("""{"results":[{"name":"Athens","latitude":37.98,"longitude":23.72,"timezone":"Europe/Athens","country":"Greece","country_code":"GR"}]}""", CardKind.WEATHER).single()
        assertEquals("37.980,23.720", f.id); assertEquals("Europe/Athens", f.sport)
        val b = """{"current":{"temperature_2m":17.6,"apparent_temperature":16.2,"relative_humidity_2m":60,"wind_speed_10m":11.0,"weather_code":2,"is_day":1},
            "daily":{"time":["2026-12-03"],"weather_code":[61],"temperature_2m_max":[19.4],"temperature_2m_min":[11.1],"precipitation_probability_max":[40]}}"""
        val c = Sky.parseWeather(f, b)
        assertEquals("18°", c.value); assertEquals("19°/11°", c.detail); assertEquals("Athens", c.title)
        assertTrue(Sky.parseWeatherPage(b).figures.any { "40%" in it.second })
        val s = Sky.sunCard(f.copy(kind = CardKind.SUN), Instant.parse("2026-12-03T12:00:00Z").toEpochMilli())
        assertEquals("Sunset", s.title); assertTrue(s.value, s.value in listOf("17:05", "17:06", "17:07"))
    }
}
