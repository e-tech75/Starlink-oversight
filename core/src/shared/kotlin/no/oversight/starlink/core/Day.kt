package no.oversight.starlink.core

/** En dato, talt i dager fra 1. januar 1970. */
data class Day(val nr: Long) : Comparable<Day> {
    private val civil: Triple<Int, Int, Int>
        get() { // Howard Hinnants regnemåte: året begynner i mars, så skuddagen kommer sist
            val z = nr + 719_468
            val era = z.floorDiv(146_097L)
            val doe = z - era * 146_097
            val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val m = if (mp < 10) mp + 3 else mp - 9
            return Triple((yoe + era * 400 + if (m <= 2) 1 else 0).toInt(), m.toInt(), (doy - (153 * mp + 2) / 5 + 1).toInt())
        }
    val dayOfMonth get() = civil.third
    val month get() = civil.second

    operator fun plus(days: Int) = Day(nr + days)
    operator fun minus(days: Int) = Day(nr - days)
    override fun compareTo(other: Day) = nr.compareTo(other.nr)

    /** Midnatt i tidssonen. Regnes to ganger, siden avviket kan være et annet ved midnatt når klokka stilles. */
    fun startMs(zone: Zone = localZone): Long {
        val utc = nr * MS
        return utc - offsetMs(utc - offsetMs(utc, zone), zone)
    }

    override fun toString() = civil.let { (y, m, d) -> "${"$y".padStart(4, '0')}-${"$m".padStart(2, '0')}-${"$d".padStart(2, '0')}" }

    companion object {
        const val MS = 86_400_000L
        fun of(t: Long, zone: Zone = localZone) = Day((t + offsetMs(t, zone)).floorDiv(MS))
        fun hour(t: Long, zone: Zone = localZone) = ((t + offsetMs(t, zone)).mod(MS) / 3_600_000).toInt()
        fun parse(s: String): Day {
            val (y0, m, d) = s.split('-').map { it.toLong() }
            val y = if (m <= 2) y0 - 1 else y0
            val era = y.floorDiv(400L)
            val yoe = y - era * 400
            val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
            return Day(era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468)
        }
    }
}
