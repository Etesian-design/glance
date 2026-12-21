package com.bompotis.etesian.glance.cards

import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyUnitTest {
    @Test fun regionalPreferenceWins() {
        assertFalse(Sky.fahrenheit(Locale.forLanguageTag("en-US-u-mu-celsius")))
        assertTrue(Sky.fahrenheit(Locale.forLanguageTag("en-GB-u-mu-fahrenhe")))
    }

    @Test fun regionDefaultWithoutPreference() {
        assertTrue(Sky.fahrenheit(Locale.forLanguageTag("en-US")))
        assertFalse(Sky.fahrenheit(Locale.forLanguageTag("en-GB")))
        assertFalse(Sky.fahrenheit(Locale.forLanguageTag("el-GR")))
    }
}
