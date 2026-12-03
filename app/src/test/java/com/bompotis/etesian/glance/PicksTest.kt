package com.bompotis.etesian.glance

import com.bompotis.etesian.glance.cards.CardKind
import com.bompotis.etesian.glance.cards.Markets
import com.bompotis.etesian.glance.cards.Picks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class PicksTest {
    @Test fun pairsStartWithTheHomeCurrency() {
        val p = Picks.pairs("GBP").map { it.id }
        assertEquals(listOf("GBP/EUR", "GBP/USD", "GBP/CHF", "GBP/JPY"), p.take(4))
        assertTrue(p.none { it.substringBefore("/") == it.substringAfter("/") })
        assertEquals(p.size, p.toSet().size)
        assertTrue(Picks.pairs().all { it.kind == CardKind.FX && it.id.split("/").all { c -> c in Markets.CURRENCIES } })
    }

    @Test fun homeIsAnEcbCurrency() {
        assertEquals("EUR", Picks.home(Locale.GERMANY))
        assertEquals("USD", Picks.home(Locale.US))
        assertEquals("EUR", Picks.home(Locale("xx", "AQ")))   // no currency there: the euro
    }

    @Test fun currencyNames() {
        assertEquals("Euro", Picks.currencyName("EUR", Locale.UK))
        assertEquals("XYZ", Picks.currencyName("XYZ", Locale.UK))
    }

    @Test fun popularStocksAreDistinctNamedSymbols() {
        val all = Picks.STOCKS.flatMap { it.items }
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertTrue(all.all { it.kind == CardKind.STOCK && " · " in it.name })
    }

    /** Yahoo's short names are padded ("SIEMENS AG      N"): the full name is shown, with single spaces. */
    @Test fun stockNamesAreClean() {
        val l = Markets.parseSearch("""{"quotes":[
            {"symbol":"SIE.DE","quoteType":"EQUITY","shortname":"SIEMENS AG       N","longname":"Siemens Aktiengesellschaft","exchDisp":"XETRA"},
            {"symbol":"X","quoteType":"EQUITY","shortname":"X  CORP    N","exchDisp":"NYSE"}]}""")
        assertEquals(listOf("Siemens Aktiengesellschaft · XETRA", "X CORP N · NYSE"), l.map { it.name })
    }
}
