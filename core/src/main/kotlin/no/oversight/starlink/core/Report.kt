package no.oversight.starlink.core

import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Grade(private val words: Words) {
    GOOD("Bra" en "Good"), OK("Greit" en "Fair"), BAD("Ikke bra" en "Poor"), NONE("For lite målt" en "Not enough data");
    val label get() = words.text
}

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
    val weather: List<Weather> = emptyList(),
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
            Fit(tr("Videomøte", "Video calls"), worst(Limits.low(ping, 100f, 200f), Limits.low(jitter, 30f, 50f), Limits.low(lossPct, 2f, 5f), Limits.high(medianUp, 3f, 1.5f))),
            Fit(tr("Spill", "Gaming"), worst(Limits.low(ping, 50f, 100f), Limits.low(jitter, 15f, 30f), Limits.low(lossPct, 1f, 2f))),
            Fit(tr("Film i 4K", "4K streaming"), worst(Limits.high(medianDown, 25f, 8f), Limits.low(lossPct, 5f, 10f))),
        )
    }

    companion object {
        fun median(v: List<Float>): Float? = v.sorted().let { if (it.isEmpty()) null else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

        fun of(from: Long, to: Long, minutes: List<Minute>, all: List<Outage>, speeds: List<Speed>, weather: List<Weather> = emptyList()): Summary {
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
                weather = weather,
            )
        }
    }
}

/** Hva slags linje loggen måler. Brukeren velger selv, for appen kan bare kjenne igjen antennen. */
enum class LineKind(private val words: Words) {
    FIBER("Fiber" en "Fibre"), STARLINK("Starlink" en "Starlink"), OTHER("Annen linje" en "Other line");
    val label get() = words.text

    companion object {
        /** Forslaget når brukeren ikke har valgt. */
        fun guess(name: String, dish: Boolean) = when {
            dish || name.contains("starlink", true) -> STARLINK
            name.contains("fib", true) -> FIBER
            else -> OTHER
        }
    }
}

/** En navngitt periode, for eksempel «Fiber» eller «Starlink». Målingene ligger i databasen, her ligger bare rammen. */
data class LineLog(val name: String, val start: Long, val end: Long, /** Sikten da loggen ble avsluttet. Null når linja ikke gikk gjennom antennen. */ val obstructedPct: Float? = null, val dish: String = "", val kind: LineKind = LineKind.guess(name, obstructedPct != null))

/** Ett punkt i rapporten, likt på skjermen, i rapporten og i sammenligningen. */
data class Line(val name: String, val value: String, val grade: Grade? = null)

object Text {
    /** Punktene som er like for alle linjer, så to logger kan stilles side om side. */
    fun lines(s: Summary, obstructedPct: Float?): List<Line> = listOf(
        Line(tr("Vurdering", "Verdict"), s.verdict(obstructedPct).label, s.verdict(obstructedPct)),
        Line(tr("Oppetid", "Uptime"), uptime(s.uptimePct), Limits.uptime(s.uptimePct)),
        Line("Ping", num(s.ping, "ms"), Limits.ping(s.ping)),
        Line("Jitter", num(s.jitter, "ms"), Limits.jitter(s.jitter)),
        Line(tr("Pakketap", "Packet loss"), num(s.lossPct, "%", 1), Limits.loss(s.lossPct)),
        Line(tr("Fart ned", "Download"), num(s.medianDown, "Mbit/s")),
        Line(tr("Fart opp", "Upload"), num(s.medianUp, "Mbit/s")),
        Line(tr("Brudd", "Outages"), "${s.outages.size}"),
        Line(tr("Nede", "Downtime"), duration(s.downtimeMs)),
    ) + s.fits().map { Line(it.name, it.grade.label, it.grade) } + Line(tr("Målt", "Measured"), duration(s.coveredMs))

    /** To logger side om side. Kolonnene er rette i skrift med fast bredde. */
    fun compare(a: Pair<LineLog, Summary>, b: Pair<LineLog, Summary>, by: String = "", zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        appendLine(tr("LINJERAPPORT: SAMMENLIGNING", "LINE REPORT: COMPARISON"))
        if (by.isNotBlank()) appendLine(tr("Utarbeidet av", "Prepared by") + ": $by")
        for ((l, s) in listOf(a, b)) appendLine("${l.name} (${l.kind.label}): ${day(s.from, zone)} ${tr("til", "to")} ${day(s.to, zone)}")
        appendLine()
        val x = lines(a.second, a.first.obstructedPct)
        val y = lines(b.second, b.first.obstructedPct)
        val w = x.maxOf { it.name.length } + 3
        val v = maxOf(x.maxOf { it.value.length }, a.first.name.length) + 3
        appendLine(" ".repeat(w) + a.first.name.padEnd(v) + b.first.name)
        x.zip(y).forEach { (p, q) -> appendLine(p.name.padEnd(w) + p.value.padEnd(v) + q.value) }
    }

    /** Filnavn uten tegn som skaper trøbbel. */
    fun fileName(kind: String, name: String, t: Long, ext: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val n = name.lowercase().replace("æ", "ae").replace("ø", "o").replace("å", "a").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
        return listOf(kind, n, DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(t).atZone(zone))).filter { it.isNotEmpty() }.joinToString("-") + ".$ext"
    }

    fun stamp(t: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern(tr("d. MMM HH:mm:ss", "d MMM HH:mm:ss"), Lang.locale).format(Instant.ofEpochMilli(t).atZone(zone))

    fun day(t: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern(tr("d. MMM yyyy HH:mm", "d MMM yyyy HH:mm"), Lang.locale).format(Instant.ofEpochMilli(t).atZone(zone))

    fun duration(ms: Long): String {
        val s = (ms + 500) / 1000
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min" + if (s % 60 > 0) " ${s % 60} s" else ""
            s < 86_400 -> "${s / 3600} ${tr("t", "h")}" + if (s / 60 % 60 > 0) " ${s / 60 % 60} min" else ""
            else -> "${s / 86_400} d" + if (s / 3600 % 24 > 0) " ${s / 3600 % 24} ${tr("t", "h")}" else ""
        }
    }

    fun num(v: Float?, unit: String = "", decimals: Int = 0): String =
        if (v == null) tr("ikke målt", "not measured") else String.format(Lang.locale, "%.${decimals}f", v) + if (unit.isEmpty()) "" else if (unit == "%") tr(" %", "%") else " $unit"

    /** Avrundes ned, så 99,996 % aldri vises som 100 %. */
    fun uptime(v: Float?): String = if (v == null) tr("ikke målt", "not measured") else String.format(Lang.locale, tr("%.2f %%", "%.2f%%"), Math.floor(v * 100.0) / 100)

    fun bytes(b: Long): String = if (b >= 1_000_000_000) String.format(Lang.locale, "%.1f GB", b / 1e9) else String.format(Lang.locale, "%.0f MB", b / 1e6)

    fun report(s: Summary, log: LineLog, by: String = "", zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        appendLine(tr("LINJERAPPORT", "LINE REPORT") + ": ${log.name}")
        appendLine(tr("Linje", "Line") + ": ${log.kind.label}")
        if (by.isNotBlank()) appendLine(tr("Utarbeidet av", "Prepared by") + ": $by")
        appendLine(tr("Periode", "Period") + ": ${day(s.from, zone)} ${tr("til", "to")} ${day(s.to, zone)}")
        appendLine(tr("Målt", "Measured") + ": ${duration(s.coveredMs)} (${num(s.coveragePct, "%")} ${tr("av perioden", "of the period")})")
        appendLine()
        appendLine(tr("Vurdering", "Verdict") + ": ${s.verdict(log.obstructedPct).label}")
        appendLine(tr("Oppetid", "Uptime") + ": ${uptime(s.uptimePct)}")
        appendLine("Ping: ${num(s.ping, "ms")} (${tr("95 % av minuttene under", "95% of minutes below")} ${num(s.pingP95, "ms")})")
        appendLine("Jitter: ${num(s.jitter, "ms")}")
        appendLine(tr("Pakketap utenom brudd", "Packet loss outside outages") + ": ${num(s.lossPct, "%", 1)}")
        appendLine(tr("Fart, median av ${s.speeds.size} tester", "Speed, median of ${s.speeds.size} tests") + ": ${num(s.medianDown, "Mbit/s")} ${tr("ned", "down")}, ${num(s.medianUp, "Mbit/s")} ${tr("opp", "up")}")
        log.obstructedPct?.let { appendLine(tr("Sikt hindret", "Obstructed") + ": ${num(it, "%", 1)}") }
        if (log.dish.isNotEmpty()) appendLine(tr("Antenne", "Dish") + ": ${log.dish}")
        appendLine()
        s.fits().forEach { appendLine("${it.name}: ${it.grade.label}") }
        appendLine()
        appendLine(tr("Brudd på linja: ${s.outages.size}, til sammen", "Line outages: ${s.outages.size}, in total") + " ${duration(s.downtimeMs)}")
        s.outages.sortedByDescending { it.durationMs }.take(20).forEach {
            appendLine("${stamp(it.start, zone)}  ${duration(it.durationMs)}  ${it.cause.title}${if (it.detail.isEmpty()) "" else " (${DishReason.show(it.detail)})"}${s.roughAt(it.start)?.takeIf { log.kind != LineKind.FIBER }?.let { r -> tr(", meldt ", ", forecast ") + r.label.mid() }.orEmpty()}")
        }
        if (s.outages.size > 20) appendLine(tr("De 20 lengste er vist. Resten ligger i CSV-fila.", "The 20 longest are shown. The rest are in the CSV file."))
        if (s.homeOutages.isNotEmpty()) appendLine(tr("Brudd hjemme (ruter eller Wi-Fi), ikke regnet med", "Outages at home (router or Wi-Fi), not counted") + ": ${s.homeOutages.size}")
        if (s.dishOnly.isNotEmpty()) appendLine(tr("Brudd bare antennen loggførte, ikke regnet med", "Outages only the dish logged, not counted") + ": ${s.dishOnly.size}")
        s.weatherNotes(log.kind).takeIf { it.isNotEmpty() }?.let { w ->
            appendLine()
            appendLine(tr("Vær (varsel fra Meteorologisk institutt)", "Weather (forecast from MET Norway)"))
            w.forEach(::appendLine)
        }
    }

    /**
     * Excel velger skilletegn etter regionen på maskinen, ikke etter språket i appen.
     * Der desimaltegnet er komma, skilles feltene med semikolon.
     */
    fun csv(outages: List<Outage>, zone: ZoneId = ZoneId.systemDefault(), comma: Boolean = DecimalFormatSymbols.getInstance().decimalSeparator == ','): String = buildString {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        val sep = if (comma) ";" else ","
        fun row(vararg v: String) = append(v.joinToString(sep)).append("\r\n")
        append('\uFEFF')
        row("Start", tr("Slutt", "End"), tr("Sekunder", "Seconds"), tr("Årsak", "Cause"), tr("Detalj", "Detail"), tr("Kilde", "Source"))
        outages.sortedBy { it.start }.forEach {
            row(
                f.format(Instant.ofEpochMilli(it.start).atZone(zone)), f.format(Instant.ofEpochMilli(it.end).atZone(zone)),
                String.format(Locale.ROOT, "%.1f", it.durationMs / 1000.0).let { n -> if (comma) n.replace('.', ',') else n },
                it.cause.title, DishReason.show(it.detail), if (it.fromDish) tr("Antennens logg", "Dish log") else tr("Appen", "App"),
            )
        }
    }
}
