package no.oversight.starlink.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Grade(val label: String) { GOOD("Bra"), OK("Greit"), BAD("Ikke bra"), NONE("For lite målt") }

/** Grensene for bra og greit. Hentet fra Linjevakt (MIT), se NOTICE.md. */
object Limits {
    fun low(v: Float?, good: Float, ok: Float) = when { v == null -> Grade.NONE; v <= good -> Grade.GOOD; v <= ok -> Grade.OK; else -> Grade.BAD }
    fun high(v: Float?, good: Float, ok: Float) = when { v == null -> Grade.NONE; v >= good -> Grade.GOOD; v >= ok -> Grade.OK; else -> Grade.BAD }
    fun ping(v: Float?) = low(v, 60f, 100f)
    fun jitter(v: Float?) = low(v, 30f, 50f)
    fun loss(v: Float?) = low(v, 1f, 3f)
    fun obstruction(v: Float?) = low(v, 1f, 2f)
    fun router(v: Float?) = low(v, 15f, 30f)
    fun uptime(v: Float?) = high(v, 99.5f, 99f)
}

data class Speed(val t: Long, val down: Float, val up: Float, val ping: Float?)

data class Fit(val name: String, val grade: Grade)

data class Summary(
    val from: Long, val to: Long, val coveredMs: Long,
    val uptimePct: Float?, val ping: Float?, val pingP95: Float?, val jitter: Float?, val lossPct: Float?,
    /** Brudd som teller for linja, sett av appen. */
    val outages: List<Outage>,
    /** Brudd hjemme: ruter eller Wi-Fi. */
    val homeOutages: List<Outage>,
    /** Brudd bare antennen har loggført, for eksempel mens appen ikke målte. */
    val dishOnly: List<Outage>,
    val speeds: List<Speed>,
) {
    val coveragePct get() = if (to <= from) 0f else (coveredMs * 100f / (to - from)).coerceIn(0f, 100f)
    val downtimeMs get() = outages.sumOf { it.durationMs }
    val medianDown get() = median(speeds.map { it.down })
    val medianUp get() = median(speeds.map { it.up })
    val enough get() = coveredMs >= 10 * 60_000L

    fun verdict(obstructedPct: Float?): Grade {
        if (!enough) return Grade.NONE
        return listOf(Limits.uptime(uptimePct), Limits.ping(ping), Limits.jitter(jitter), Limits.loss(lossPct), Limits.obstruction(obstructedPct))
            .filter { it != Grade.NONE }.maxByOrNull { it.ordinal } ?: Grade.NONE
    }

    fun fits(): List<Fit> {
        fun worst(vararg g: Grade) = if (g.any { it == Grade.NONE } || !enough) Grade.NONE else g.maxBy { it.ordinal }
        return listOf(
            Fit("Videomøte", worst(Limits.low(ping, 100f, 200f), Limits.low(jitter, 30f, 50f), Limits.low(lossPct, 2f, 5f), Limits.high(medianUp, 3f, 1.5f))),
            Fit("Spill", worst(Limits.low(ping, 50f, 100f), Limits.low(jitter, 15f, 30f), Limits.low(lossPct, 1f, 2f))),
            Fit("Film i 4K", worst(Limits.high(medianDown, 25f, 8f), Limits.low(lossPct, 5f, 10f))),
        )
    }

    companion object {
        fun median(v: List<Float>): Float? = v.sorted().let { if (it.isEmpty()) null else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

        fun of(from: Long, to: Long, minutes: List<Minute>, all: List<Outage>, speeds: List<Speed>): Summary {
            val mm = minutes.filter { it.t in from..to }
            val seen = all.filter { it.end >= from && it.start <= to }
            val app = seen.filter { !it.fromDish }
            val covered = mm.sumOf { it.coveredMs }
            val line = app.filter { it.cause.countsForLine }
            val pings = mm.mapNotNull { it.ping }.sorted()
            val sent = mm.sumOf { it.sent }
            // Pakketap regnes utenom selve bruddene, ellers telles samme feil to ganger.
            val calm = mm.filter { m -> app.none { it.overlaps(m.t, m.t + 60_000, 0) } }
            val calmSent = calm.sumOf { it.sent }
            return Summary(
                from, to, covered,
                uptimePct = if (covered <= 0) null else (100f - line.sumOf { it.durationMs } * 100f / covered).coerceIn(0f, 100f),
                ping = median(pings),
                pingP95 = pings.getOrNull((pings.size * 95) / 100),
                jitter = median(mm.mapNotNull { it.jitter }),
                lossPct = if (sent == 0 || calmSent == 0) null else calm.sumOf { it.lost } * 100f / calmSent,
                outages = line,
                homeOutages = app.filter { !it.cause.countsForLine },
                dishOnly = seen.filter { d -> d.fromDish && app.none { it.overlaps(d.start, d.end) } },
                speeds = speeds.filter { it.t in from..to },
            )
        }
    }
}

object Text {
    private val NO = Locale.forLanguageTag("nb-NO")
    fun stamp(t: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("d. MMM HH:mm:ss", NO).format(Instant.ofEpochMilli(t).atZone(zone))

    fun day(t: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("d. MMM yyyy HH:mm", NO).format(Instant.ofEpochMilli(t).atZone(zone))

    fun duration(ms: Long): String {
        val s = (ms + 500) / 1000
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min" + if (s % 60 > 0) " ${s % 60} s" else ""
            s < 86_400 -> "${s / 3600} t" + if (s / 60 % 60 > 0) " ${s / 60 % 60} min" else ""
            else -> "${s / 86_400} d" + if (s / 3600 % 24 > 0) " ${s / 3600 % 24} t" else ""
        }
    }

    fun num(v: Float?, unit: String = "", decimals: Int = 0): String =
        if (v == null) "ikke målt" else String.format(NO, "%.${decimals}f", v) + if (unit.isEmpty()) "" else " $unit"

    /** Avrundes ned, så 99,996 % aldri vises som 100 %. */
    fun uptime(v: Float?): String = if (v == null) "ikke målt" else String.format(NO, "%.2f %%", Math.floor(v * 100.0) / 100)

    fun bytes(b: Long): String = if (b >= 1_000_000_000) String.format(NO, "%.1f GB", b / 1e9) else String.format(NO, "%.0f MB", b / 1e6)

    fun report(s: Summary, dish: DishStatus?, name: String, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        appendLine("STARLINK: TESTRAPPORT")
        if (name.isNotBlank()) appendLine("Utarbeidet av: $name")
        appendLine("Periode: ${day(s.from, zone)} til ${day(s.to, zone)}")
        appendLine("Målt: ${duration(s.coveredMs)} (${num(s.coveragePct, "%")} av perioden)")
        appendLine()
        appendLine("Vurdering: ${s.verdict(dish?.obstructedPct).label}")
        appendLine("Oppetid: ${uptime(s.uptimePct)}")
        appendLine("Ping: ${num(s.ping, "ms")} (95 % av minuttene under ${num(s.pingP95, "ms")})")
        appendLine("Jitter: ${num(s.jitter, "ms")}")
        appendLine("Pakketap utenom brudd: ${num(s.lossPct, "%", 1)}")
        appendLine("Fart, median av ${s.speeds.size} tester: ${num(s.medianDown, "Mbit/s")} ned, ${num(s.medianUp, "Mbit/s")} opp")
        dish?.let {
            appendLine("Sikt hindret: ${num(it.obstructedPct, "%", 1)}")
            appendLine("Antenne: ${it.hardware}, programvare ${it.software}")
        }
        appendLine()
        s.fits().forEach { appendLine("${it.name}: ${it.grade.label}") }
        appendLine()
        appendLine("Brudd på linja: ${s.outages.size}, til sammen ${duration(s.downtimeMs)}")
        s.outages.sortedByDescending { it.durationMs }.take(20).forEach {
            appendLine("${stamp(it.start, zone)}  ${duration(it.durationMs)}  ${it.cause.title}${if (it.detail.isEmpty()) "" else " (${it.detail})"}")
        }
        if (s.outages.size > 20) appendLine("De 20 lengste er vist. Resten ligger i CSV-fila.")
        if (s.homeOutages.isNotEmpty()) appendLine("Brudd hjemme (ruter eller Wi-Fi), ikke regnet med: ${s.homeOutages.size}")
        if (s.dishOnly.isNotEmpty()) appendLine("Brudd bare antennen loggførte, ikke regnet med: ${s.dishOnly.size}")
    }

    fun csv(outages: List<Outage>, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        append('\uFEFF').append("Start;Slutt;Sekunder;Årsak;Detalj;Kilde\r\n")
        outages.sortedBy { it.start }.forEach {
            append(f.format(Instant.ofEpochMilli(it.start).atZone(zone))).append(';')
            append(f.format(Instant.ofEpochMilli(it.end).atZone(zone))).append(';')
            append(String.format(NO, "%.1f", it.durationMs / 1000.0)).append(';')
            append(it.cause.title).append(';').append(it.detail).append(';')
            append(if (it.fromDish) "Antennens logg" else "Appen").append("\r\n")
        }
    }
}
