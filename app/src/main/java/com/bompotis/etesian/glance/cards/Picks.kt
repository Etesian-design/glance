package com.bompotis.etesian.glance.cards

import java.util.Currency
import java.util.Locale

/**
 * What the stock and rate pickers offer before anything is typed (owner 2026-12-03: "make it easier to pick stocks"):
 * the main indices, well-known companies and coins, as Yahoo symbols; and exchange rates for the phone's own currency.
 */
object Picks {
    class Group(val title: String, val items: List<Follow>)

    private fun s(symbol: String, name: String, where: String) = Follow(CardKind.STOCK, symbol, "$name · $where")

    val STOCKS = listOf(
        Group("Indices", listOf(
            s("^GSPC", "S&P 500", "US"), s("^DJI", "Dow Jones", "US"), s("^IXIC", "Nasdaq Composite", "US"),
            s("^STOXX50E", "Euro Stoxx 50", "Europe"), s("^FTSE", "FTSE 100", "UK"), s("^GDAXI", "DAX", "Germany"),
            s("^FCHI", "CAC 40", "France"), s("^N225", "Nikkei 225", "Japan"), s("^HSI", "Hang Seng", "Hong Kong"),
            s("GD.AT", "Athens General", "Greece"))),
        Group("Companies", listOf(
            s("AAPL", "Apple", "Nasdaq"), s("MSFT", "Microsoft", "Nasdaq"), s("NVDA", "Nvidia", "Nasdaq"),
            s("GOOGL", "Alphabet", "Nasdaq"), s("AMZN", "Amazon", "Nasdaq"), s("META", "Meta", "Nasdaq"),
            s("TSLA", "Tesla", "Nasdaq"), s("NOK", "Nokia", "NYSE"), s("ASML", "ASML", "Nasdaq"), s("SAP", "SAP", "NYSE"))),
        Group("Crypto and commodities", listOf(
            s("BTC-USD", "Bitcoin", "USD"), s("ETH-USD", "Ether", "USD"), s("GC=F", "Gold", "futures"),
            s("CL=F", "Crude oil", "futures"))),
    )

    /** "Euro", "US Dollar"; the code itself where the phone has no name for it. */
    fun currencyName(code: String, locale: Locale = Locale.getDefault()): String =
        runCatching { Currency.getInstance(code).getDisplayName(locale) }.getOrNull()?.takeIf { it != code }
            ?.replaceFirstChar { it.titlecase(locale) } ?: code

    /** The phone's currency, if the ECB publishes it; else the euro. */
    fun home(locale: Locale = Locale.getDefault()): String =
        runCatching { Currency.getInstance(locale).currencyCode }.getOrNull()?.takeIf { it in Markets.CURRENCIES } ?: "EUR"

    fun fx(from: String, to: String) = Follow(CardKind.FX, "$from/$to", "$from → $to")

    /** Popular rates, the phone's own currency first: against the euro, dollar, pound, franc and yen. */
    fun pairs(home: String = home()): List<Follow> {
        val majors = listOf("EUR", "USD", "GBP", "CHF", "JPY").filter { it != home }
        val own = majors.map { fx(home, it) }
        val more = listOf("EUR/USD", "GBP/USD", "USD/JPY", "EUR/GBP", "EUR/CHF", "USD/CNY")
            .map { it.split("/").let { (a, b) -> fx(a, b) } }
        return (own + more).distinctBy { it.key }.filter { it.id.substringBefore("/") != it.id.substringAfter("/") }
    }
}
