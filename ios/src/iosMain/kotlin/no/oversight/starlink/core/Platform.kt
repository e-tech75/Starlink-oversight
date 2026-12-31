package no.oversight.starlink.core

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleCountryCode
import platform.Foundation.NSLocaleDecimalSeparator
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSNumberFormatterRoundHalfUp
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSTimeZone
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime_nsec_np

// Det kjernen trenger fra iOS. Android har sin egen utgave i core/src/main, med de samme navnene.

class IOException(message: String?) : Exception(message)
typealias Zone = NSTimeZone

val localZone: Zone get() = NSTimeZone.localTimeZone
fun nowMs() = (NSDate().timeIntervalSince1970 * 1000).toLong()
fun nanos() = clock_gettime_nsec_np(CLOCK_MONOTONIC.toUInt()).toLong()

// Kan ikke hete locale(): formattererne har en egen funksjon med det navnet, og den ville blitt valgt.
private fun chosen() = NSLocale(if (Lang.english) "en_GB" else "nb_NO")
private fun date(t: Long) = NSDate.dateWithTimeIntervalSince1970(t / 1000.0)

/** Tidspunkt etter et mønster som «d. MMM HH:mm», med månedsnavn på valgt språk. */
fun timeText(t: Long, pattern: String, zone: Zone = localZone): String = NSDateFormatter().run {
    locale = chosen()
    timeZone = zone
    dateFormat = pattern
    stringFromDate(date(t))
}

/** Desimaltall med skilletegnet i valgt språk. */
fun decimals(v: Double, n: Int): String = NSNumberFormatter().run {
    locale = chosen()
    numberStyle = NSNumberFormatterDecimalStyle
    usesGroupingSeparator = false
    roundingMode = NSNumberFormatterRoundHalfUp
    minimumFractionDigits = n.toULong()
    maximumFractionDigits = n.toULong()
    stringFromNumber(NSNumber(v)) ?: v.toString()
}

fun offsetMs(t: Long, zone: Zone = localZone): Long = zone.secondsFromGMTForDate(date(t)) * 1000L

/** Landskoden enheten er satt til, for eksempel «NO». Tom når den ikke er kjent. */
fun deviceRegion(): String = (NSLocale.currentLocale.objectForKey(NSLocaleCountryCode) as? String)?.uppercase() ?: ""

/** Om enheten skriver desimaler med komma. */
fun usesComma() = NSLocale.currentLocale.objectForKey(NSLocaleDecimalSeparator) == ","

/** Én tråd om gangen. Samme tråd kan gå inn flere ganger. */
class Lock {
    private val lock = NSRecursiveLock()
    fun <T> use(f: () -> T): T {
        lock.lock()
        try { return f() } finally { lock.unlock() }
    }
}
