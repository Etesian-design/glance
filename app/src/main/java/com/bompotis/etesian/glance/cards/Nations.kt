package com.bompotis.etesian.glance.cards

import java.util.Locale

/**
 * Countries: their flags (the phone's own emoji font, no pictures), and the national basketball sides. ESPN has almost
 * none of those and LiveScore has no team search, so its ids are kept here (gathered 2026-12-03 from its FIBA games):
 * every side can be found and followed at any time of the year.
 */
object Nations {
    /** "GR" as a flag; "gb-eng" and the like as their own. */
    fun flag(code: String): String = when {
        code.length == 2 -> code.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
        code.startsWith("gb-") -> String(Character.toChars(0x1F3F4)) + ("gb" + code.drop(3)).map { String(Character.toChars(0xE0000 + it.code)) }.joinToString("") +
            String(Character.toChars(0xE007F))
        else -> ""
    }

    private val ALIASES = mapOf("england" to "gb-eng", "scotland" to "gb-sct", "wales" to "gb-wls", "great britain" to "GB", "usa" to "US",
        "turkiye" to "TR", "türkiye" to "TR", "turkey" to "TR", "czech republic" to "CZ", "czechia" to "CZ", "ivory coast" to "CI",
        "côte d'ivoire" to "CI", "dr congo" to "CD", "congo dr" to "CD", "chinese taipei" to "TW", "bosnia and herzegovina" to "BA", "bosnia-herzegovina" to "BA",
        "republic of ireland" to "IE", "hong kong" to "HK", "macedonia" to "MK", "korea republic" to "KR", "china pr" to "CN", "palestine" to "PS",
        "trinidad and tobago" to "TT", "antigua and barbuda" to "AG", "cape verde islands" to "CV", "holland" to "NL", "myanmar" to "MM",
        "st lucia" to "LC", "st kitts and nevis" to "KN", "united states men" to "US")
    private val BY_NAME: Map<String, String> by lazy {
        Locale.getISOCountries().associateBy { Locale("", it).getDisplayCountry(Locale.ENGLISH).lowercase().replace("&", "and") } + ALIASES
    }

    /** The country a national side plays for ("Greece U21", "Spain W"): its code, or null for a club. */
    fun of(team: String): String? = BY_NAME[team.trim().lowercase().replace("&", "and")
        .replace(Regex("\\s+(w|women|men|u-?\\d\\d|7s|a)(?=\\s|$)"), "").trim()]

    // ESPN's competition codes ("gre.1") start with football's three letters, which are not always ISO's.
    private val FOOTBALL = mapOf("eng" to "gb-eng", "sco" to "gb-sct", "wal" to "gb-wls", "nir" to "GB", "ger" to "DE", "ned" to "NL",
        "gre" to "GR", "por" to "PT", "den" to "DK", "sui" to "CH", "cro" to "HR", "bul" to "BG", "rsa" to "ZA", "uru" to "UY", "par" to "PY",
        "chi" to "CL", "crc" to "CR", "gua" to "GT", "hon" to "HN", "slv" to "SV", "ksa" to "SA", "uae" to "AE", "alg" to "DZ", "ngr" to "NG")
    private val ISO3: Map<String, String> by lazy {
        Locale.getISOCountries().associateBy { runCatching { Locale("", it).isO3Country.lowercase() }.getOrDefault("") }
    }
    /** The country of a football competition's code, or null (a continental one). */
    fun ofLeague(slug: String): String? = slug.substringBefore(".", "").takeIf { it.length == 3 }?.let { FOOTBALL[it] ?: ISO3[it] }

    /** The sport's ball, from the phone's emoji font. */
    fun ball(sport: String) = when (sport) {
        "soccer" -> "\u26BD"; "basketball" -> "\uD83C\uDFC0"; "football" -> "\uD83C\uDFC8"; "baseball" -> "\u26BE"
        "hockey" -> "\uD83C\uDFD2"; "rugby" -> "\uD83C\uDFC9"; "cricket" -> "\uD83C\uDFCF"; else -> ""
    }
    fun sport(sport: String) = when (sport) {
        "soccer" -> "Football"; "football" -> "American football"; "hockey" -> "Ice hockey"; else -> sport.replaceFirstChar { it.uppercase() }
    }

    /** National basketball sides named like [q] (also by another name: "Turkey", "United States"). */
    fun basketball(q: String): List<Follow> {
        val want = q.trim().lowercase().removeSuffix(" basketball").removeSuffix(" women").removeSuffix(" men"); if (want.length < 2) return emptyList()
        val code = of(want)
        return SIDES.filter { (f, _) -> want in f.name.lowercase() || (code != null && f.country == code) }.map { it.first }
    }
    fun isBasketball(f: Follow) = f.sport == "basketball" && SIDES.any { it.first.id == f.id }
    fun womens(f: Follow) = SIDES.any { it.first.id == f.id && it.second }

    /** When the sides play (FIBA's windows and final tournaments, men's and women's), as first and last day. */
    val WINDOWS = listOf("20260311" to "20260317", "20260702" to "20260706", "20260827" to "20260913", "20261111" to "20261118",
        "20261126" to "20261130", "20270225" to "20270301", "20270827" to "20270912")

    private val SIDES: List<Pair<Follow, Boolean>> by lazy {
        DATA.trim().lines().map { l ->
            val (id, name, g, badge) = l.trim().split("|")
            Follow(CardKind.TEAM, "ls:$id", "$name · " + (if (g == "w") "Women's" else "Men's") + " national team", "basketball", LiveScore.LEAGUE,
                if (badge.isEmpty()) "" else LiveScore.BADGES + badge, of(name).orEmpty()) to (g == "w")
        }
    }
    /** LiveScore id, name, men or women, badge. */
    private const val DATA = """
        8406|Angola|m|enet/58676.png
        8416|Argentina|m|enet/58677.png
        8402|Australia|m|enet/58678.png
        6363|Austria|m|enet/790138.png
        187792|Bahamas|m|enet/934673.png
        6443|Belgium|m|enet/246480.png
        6448|Bosnia and Herzegovina|m|enet/58806.png
        8410|Brazil|m|enet/59411.png
        187789|Cameroon|m|enet/135272.png
        8404|Canada|m|enet/135274.png
        187784|Cape Verde|m|enet/135270.png
        9600|Chile|m|enet/934668.png
        8441|China|m|enet/58680.png
        187782|Chinese Taipei|m|enet/934516.png
        187795|Colombia|m|enet/934670.png
        6449|Croatia|m|enet/58801.png
        187779|Cuba|m|enet/934671.png
        287469|Cyprus|m|enet/790135.png
        6454|Czech Republic|m|enet/80636.png
        187786|DR Congo|m|enet/934530.png
        6455|Denmark|m|teambadge/denmark-bball.png
        8442|Dominican Republic|m|teambadge/dominican-republic.png
        187787|Egypt|m|enet/520545.png
        6369|Estonia|m|enet/604577.png
        6365|Finland|m|enet/282594.png
        6453|France|m|enet/58805.png
        6437|Georgia|m|enet/246481.png
        6452|Germany|m|enet/58798.png
        6440|Great Britain|m|enet/171210.png
        6507|Greece|m|enet/58673.png
        358451|Guam|m|enet/1483426.png
        187794|Guinea|m|enet/934525.png
        6435|Hungary|m|enet/790148.png
        187783|Iceland|m|enet/604575.png
        187774|India|m|enet/934518.png
        8407|Iran|m|enet/128464.png
        358450|Iraq|m|enet/934521.png
        6362|Israel|m|enet/58807.png
        6370|Italy|m|enet/58670.png
        8412|Ivory Coast|m|enet/191439.png
        373203|Jamaica|m|
        8438|Japan|m|enet/59409.png
        8418|Jordan|m|enet/191440.png
        6447|Latvia|m|enet/58808.png
        9605|Lebanon|m|enet/59406.png
        362988|Libya|m|
        6444|Lithuania|m|enet/58674.png
        362989|Madagascar|m|
        9604|Mali|m|enet/934527.png
        8523|Mexico|m|enet/520547.png
        6439|Montenegro|m|enet/246484.png
        6446|Netherlands|m|enet/604576.png
        8437|New Zealand|m|enet/58681.png
        362990|Nicaragua|m|
        8449|Nigeria|m|enet/59405.png
        9625|Panama|m|enet/59408.png
        8445|Philippines|m|enet/520546.png
        6361|Poland|m|enet/80643.png
        187781|Portugal|m|enet/80634.png
        8401|Puerto Rico|m|teambadge/puerto-rico.png
        9626|Qatar|m|enet/59410.png
        6358|Romania|m|enet/812971.png
        9602|Rwanda|m|enet/934528.png
        187777|Saudi Arabia|m|enet/1292713.png
        8405|Senegal|m|enet/59412.png
        6366|Serbia|m|enet/58675.png
        6436|Slovenia|m|enet/58804.png
        8439|South Korea|m|enet/135271.png
        187790|South Sudan|m|enet/1292707.png
        6359|Spain|m|enet/58671.png
        6450|Sweden|m|enet/409392.png
        6438|Switzerland|m|enet/790134.png
        9624|Syria|m|enet/934517.png
        8440|Tunisia|m|enet/191441.png
        6445|Türkiye|m|enet/58802.png
        8413|USA|m|enet/58672.png
        187785|Uganda|m|enet/934526.png
        6364|Ukraine|m|enet/58800.png
        8550|Uruguay|m|enet/934662.png
        8411|Venezuela|m|enet/59407.png
        383459|Argentina|w|
        138832|Australia|w|enet/58679.png
        194186|Austria|w|enet/1305685.png
        276858|Azerbaijan|w|enet/1573277.png
        7074|Belgium|w|enet/815629.png
        7061|Bosnia and Herzegovina|w|enet/1014586.png
        383456|Brazil|w|enet/58683.png
        7066|Bulgaria|w|enet/1014600.png
        138826|Canada|w|enet/338363.png
        138831|China|w|enet/58684.png
        383457|Colombia|w|
        7068|Croatia|w|enet/338361.png
        386537|Cyprus|w|enet/1846574.png
        7123|Czech Republic|w|enet/58685.png
        7128|Denmark|w|enet/1111823.png
        7059|Estonia|w|enet/1014589.png
        7073|Finland|w|enet/1014596.png
        8562|France|w|enet/338364.png
        7069|Germany|w|enet/1014603.png
        7063|Great Britain|w|enet/321508.png
        7119|Greece|w|enet/58686.png
        7056|Hungary|w|enet/602538.png
        7120|Iceland|w|enet/1014588.png
        194184|Ireland|w|enet/1305686.png
        7233|Israel|w|enet/1014592.png
        7129|Italy|w|enet/457129.png
        138829|Japan|w|enet/58687.png
        7071|Latvia|w|enet/131397.png
        7131|Lithuania|w|enet/457132.png
        194185|Luxembourg|w|enet/1305687.png
        223150|Mali|w|enet/128465.png
        7127|Montenegro|w|enet/457124.png
        7277|Netherlands|w|enet/1014598.png
        383461|New Zealand|w|enet/58688.png
        138833|Nigeria|w|enet/58689.png
        7070|North Macedonia|w|enet/1014612.png
        386538|Norway|w|enet/1846595.png
        383458|Philippines|w|
        7237|Poland|w|enet/602537.png
        7077|Portugal|w|enet/1014594.png
        138830|Puerto Rico|w|enet/1230112.png
        7124|Romania|w|enet/602539.png
        383460|Senegal|w|enet/762074.png
        7122|Serbia|w|enet/457133.png
        7057|Slovakia|w|enet/457128.png
        7067|Slovenia|w|enet/815628.png
        138827|South Korea|w|enet/58691.png
        383455|South Sudan|w|
        8561|Spain|w|enet/58692.png
        7126|Sweden|w|enet/457130.png
        7062|Switzerland|w|enet/1014606.png
        7130|Türkiye|w|enet/338362.png
        138828|USA|w|enet/58693.png
        7076|Ukraine|w|enet/457127.png
    """
}
