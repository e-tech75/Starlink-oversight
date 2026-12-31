package no.oversight.starlink.core

import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Det kjernen trenger fra Java. iOS har sin egen utgave av denne fila, med de samme navnene.

typealias IOException = java.io.IOException
typealias Zone = ZoneId

val localZone: Zone get() = ZoneId.systemDefault()
fun nowMs() = System.currentTimeMillis()
fun nanos() = System.nanoTime()

private val norwegian = Locale.forLanguageTag("nb-NO")
private val locale get() = if (Lang.english) Locale.UK else norwegian

/** Tidspunkt etter et mønster som «d. MMM HH:mm», med månedsnavn på valgt språk. */
fun timeText(t: Long, pattern: String, zone: Zone = localZone): String = DateTimeFormatter.ofPattern(pattern, locale).format(Instant.ofEpochMilli(t).atZone(zone))

/** Desimaltall med skilletegnet i valgt språk. */
fun decimals(v: Double, n: Int): String = String.format(locale, "%.${n}f", v)

fun offsetMs(t: Long, zone: Zone = localZone): Long = zone.rules.getOffset(Instant.ofEpochMilli(t)).totalSeconds * 1000L

/** Landskoden enheten er satt til, for eksempel «NO». Tom når den ikke er kjent. */
fun deviceRegion(): String = Locale.getDefault().country.uppercase(Locale.ROOT)

/** Om enheten skriver desimaler med komma. */
fun usesComma() = DecimalFormatSymbols.getInstance().decimalSeparator == ','

/** Én tråd om gangen. Samme tråd kan gå inn flere ganger. */
class Lock {
    fun <T> use(f: () -> T): T = synchronized(this) { f() }
}
