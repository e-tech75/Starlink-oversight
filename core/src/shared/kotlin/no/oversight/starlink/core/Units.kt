package no.oversight.starlink.core

import kotlin.math.roundToInt

/** Måleenhetene folk er vant til der de bor. [region] er landskoden enheten er satt til, og språket i appen spiller ingen rolle. */
class Units(private val region: String = deviceRegion()) {
    fun temp(c: Float) = "${(if (region in FAHRENHEIT) c * 9 / 5 + 32 else c).roundToInt()}°" // roundToInt gir aldri minus null
    fun rain(mm: Float) = if (region in FAHRENHEIT) Text.num(mm / 25.4f, "in", 2) else Text.num(mm, "mm", 1)
    fun wind(ms: Float) = when (region) {
        in MPH -> Text.num(ms * 2.23694f, "mph")
        in NORDIC -> Text.num(ms, "m/s")
        else -> Text.num(ms * 3.6f, "km/h")
    }

    private companion object {
        val FAHRENHEIT = setOf("US", "PR", "GU", "VI", "AS", "MP", "BS", "BZ", "KY", "PW", "FM", "MH", "LR")
        val MPH = FAHRENHEIT + "GB"
        val NORDIC = setOf("", "NO", "SJ", "SE", "DK", "FI", "IS", "FO", "GL", "AX")
    }
}
