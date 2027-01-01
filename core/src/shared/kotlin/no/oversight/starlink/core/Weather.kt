package no.oversight.starlink.core

/** Varselet for én time. Ikke en måling på stedet. */
data class Weather(val t: Long, val temp: Float?, val rain: Float?, val wind: Float?, /** Navnet på værsymbolet hos Meteorologisk institutt, for eksempel «sleetshowers_day». */ val symbol: String) {
    val night get() = symbol.endsWith("_night")
    val sky get() = when {
        "thunder" in symbol -> Sky.THUNDER
        "sleet" in symbol -> Sky.SLEET
        "snow" in symbol -> Sky.SNOW
        "rain" in symbol -> Sky.RAIN
        symbol.startsWith("clearsky") -> Sky.CLEAR
        symbol.startsWith("fair") -> Sky.FAIR
        symbol.startsWith("partly") -> Sky.PARTLY
        symbol.startsWith("fog") -> Sky.FOG
        else -> Sky.CLOUDY
    }

    /** Vær som kan merkes på en antenne ute. Null når det ikke betyr noe. */
    val rough get() = when {
        "sleet" in symbol -> Rough.SLEET
        "snow" in symbol && (temp ?: 0f) > -1f -> Rough.WET_SNOW
        "heavyrain" in symbol || "rain" in symbol && (rain ?: 0f) >= 3f -> Rough.HEAVY_RAIN
        (wind ?: 0f) >= 13.9f -> Rough.WIND // stiv kuling
        else -> null
    }
    val label get() = if (rough == Rough.WET_SNOW && sky == Sky.SNOW) Rough.WET_SNOW.label else sky.label

    companion object {
        const val HOUR = 3_600_000L
        fun hour(t: Long) = t / HOUR * HOUR
    }
}

enum class Sky(val names: Words) {
    CLEAR("Klarvær" en "Clear"), FAIR("Lettskyet" en "Mostly clear"), PARTLY("Delvis skyet" en "Partly cloudy"), CLOUDY("Skyet" en "Cloudy"), FOG("Tåke" en "Fog"),
    RAIN("Regn" en "Rain"), SLEET("Sludd" en "Sleet"), SNOW("Snø" en "Snow"), THUNDER("Torden" en "Thunder");
    val label get() = names.text
    val wet get() = this == RAIN || this == SLEET || this == SNOW || this == THUNDER
}

enum class Rough(private val words: Words, private val help: Words) {
    SLEET("Sludd" en "Sleet", "Kan gi lavere fart, og kan legge seg på antennen." en "May lower the speed, and can settle on the dish."),
    WET_SNOW("Våt snø" en "Wet snow", "Kan gi lavere fart, og kan legge seg på antennen." en "May lower the speed, and can settle on the dish."),
    HEAVY_RAIN("Kraftig regn" en "Heavy rain", "Kan gi lavere fart og korte brudd." en "May lower the speed and cause short outages."),
    WIND("Sterk vind" en "Strong wind", "Sjekk at antennen sitter godt." en "Check that the dish is firmly mounted.");
    val label get() = words.text
    val advice get() = help.text
}

/** Det været kan ha hatt å si for linja. Tom når ingenting falt sammen, og alltid for fiber, som ligger skjermet. */
fun Summary.weatherNotes(kind: LineKind): List<String> {
    if (kind == LineKind.FIBER) return emptyList()
    val hours = weather.filter { it.t + Weather.HOUR > from && it.t < to }
    val out = Rough.entries.mapNotNull { r ->
        val n = outages.count { roughAt(it.start) == r }
        if (n == 0) return@mapNotNull null
        val h = hours.count { it.rough == r }
        tr("$n av ${outages.size} brudd kom mens det var meldt ${r.label.mid()} ($h av ${hours.size} timer).", "$n of ${outages.size} outages came while ${r.label.mid()} was forecast ($h of ${hours.size} hours).")
    }.toMutableList()
    val (bad, calm) = speeds.filter { s -> hours.any { it.t == Weather.hour(s.t) } }.partition { roughAt(it.t) != null }
    if (bad.size >= 2 && calm.size >= 2) {
        val b = Summary.median(bad.map { it.down })!!
        val c = Summary.median(calm.map { it.down })!!
        if (b < c * 0.8f) out += tr("Fart ned i slikt vær: ${Text.num(b, "Mbit/s")}, ellers ${Text.num(c, "Mbit/s")}.", "Download in such weather: ${Text.num(b, "Mbit/s")}, otherwise ${Text.num(c, "Mbit/s")}.")
    }
    if (out.isNotEmpty()) out += tr("Det skjedde samtidig, men været trenger ikke være årsaken.", "It happened at the same time, but the weather need not be the cause.")
    return out
}

fun Summary.roughAt(t: Long): Rough? = Weather.hour(t).let { h -> weather.firstOrNull { it.t == h }?.rough }

val WEAK_IN_WEATHER = "Svakere signal, trolig været" en "Weaker signal, probably the weather"

/** Navn og forklaring til et varsel fra antennen. Svakt signal i nedbør er som regel bare været, og da er det ingenting å gjøre. */
fun DishAlert.explain(now: Weather?): Pair<Words, Words> {
    if (this != DishAlert.LOW_SIGNAL || now == null || !now.sky.wet) return names to help
    val sky = now.sky.names
    return WEAK_IN_WEATHER to
        ("Det er meldt ${sky.no.mid()} nå. Det kan gi lavere fart og korte brudd, og går som regel over av seg selv. Blir varselet stående i oppholdsvær, se etter snø på antennen." en
            "The forecast says ${sky.en.mid()} now. It can mean lower speed and short outages, and usually passes by itself. If the alert stays on in dry weather, look for snow on the dish.")
}
