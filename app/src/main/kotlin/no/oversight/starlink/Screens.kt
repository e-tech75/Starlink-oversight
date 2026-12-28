package no.oversight.starlink

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Limits
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.Summary
import no.oversight.starlink.core.alignment
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import no.oversight.starlink.core.Text as T

private const val DAY = 86_400_000L
private val NO = Locale.forLanguageTag("nb-NO")
private val clock = DateTimeFormatter.ofPattern("HH:mm:ss", NO)
private val short = DateTimeFormatter.ofPattern("d. MMM HH:mm", NO)
private fun DateTimeFormatter.at(t: Long) = format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))

private fun load(db: Db, from: Long, to: Long) = Summary.of(from, to, db.minutes(from, to), db.outages(from, to), db.speeds(from, to))
private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

// ---------- Nå ----------

@Composable
fun NowScreen(l: Live, m: Monitor, pad: PaddingValues) {
    val sum by dbState(m, l.rev, l.demo, null as Summary?) { System.currentTimeMillis().let { n -> load(it, n - DAY, n) } }
    var always by remember { mutableStateOf(m.settings.alwaysOn) }
    val setAlways = rememberAlwaysOn(m) { always = it }
    val grade = l.grade()

    Cards(pad) {
        card(null) {
            when (l.mode) {
                Mode.OK -> Dial(
                    l.ping?.roundToInt()?.toString() ?: "...", "ms ping",
                    when (grade) { Grade.GOOD -> "Linja er god"; Grade.OK -> "Linja er litt treg"; Grade.BAD -> "Linja er treg"; Grade.NONE -> "Linja er oppe" },
                    sum?.takeIf { it.enough }?.let { "${T.uptime(it.uptimePct)} oppetid siste døgn" } ?: "Jitter ${T.num(l.jitter, "ms")}",
                    (l.ping ?: 0f) / 100f, grade, l.pings.size,
                )
                Mode.DOWN -> {
                    val since = l.outageSince ?: 0
                    Dial(T.duration((l.pings.lastOrNull()?.first ?: since) - since), "uten nett", "Linja er nede", "Siden ${clock.at(since)}", 1f, Grade.BAD, l.pings.size)
                    Text("Trolig årsak: ${l.outageCause?.title?.lowercase() ?: "ukjent"}", fontWeight = FontWeight.SemiBold)
                    Note(l.outageCause?.advice.orEmpty())
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GradeIcon(Grade.NONE, 36)
                        Text(
                            when (l.mode) {
                                Mode.NO_LAN -> if (l.blocked) "Får ikke målt på dette nettet" else "Ikke på hjemmenettet"
                                Mode.NOT_STARLINK -> if (l.dishMissing) "Fant ikke antennen" else "Leter etter antennen"
                                else -> "Starter"
                            },
                            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        )
                    }
                    Note(
                        when {
                            l.blocked -> "Android lar ikke appen bruke Wi-Fi direkte. Som regel er en VPN eller reklameblokkering på. Slå den av, eller gi Starlink Oversight unntak i den."
                            l.mode == Mode.NO_LAN -> "Koble enheten til Wi-Fi hjemme. Mobilnettet måles ikke."
                            l.dishMissing -> "Ingen Starlink-antenne svarte på dette nettet, så ingenting lagres. Bruker du egen ruter, kan den stenge for 192.168.100.1."
                            else -> "Tar noen sekunder."
                        }
                    )
                    if (l.mode == Mode.NOT_STARLINK && l.dishMissing) Action("Mål dette nettet likevel", primary = false) { m.settings.anyNetwork = true }
                    if (!l.demo && (l.mode == Mode.NO_LAN || l.dishMissing)) Action("Prøv appen med demotall", primary = false) { m.setDemo(true) }
                }
            }
        }

        card("Veien ut") {
            val down = l.mode == Mode.DOWN
            val d = l.dish
            val rssi = l.lan?.rssi ?: if (l.demo) -52 else null
            Path(
                listOf(
                    if (l.lan?.wifi == false) Hop(Icons.Outlined.Cable, "Kabel", "tilkoblet", Grade.GOOD)
                    else Hop(Icons.Outlined.Wifi, "Wi-Fi", rssi?.let { "$it dBm" } ?: "ikke målt", Limits.high(rssi?.toFloat(), -65f, -75f)),
                    Hop(
                        Icons.Outlined.Router, "Ruter", if (!l.gwKnown) "ikke målt" else l.gwMs?.let { T.num(it, "ms") } ?: "svarer ikke",
                        if (!l.gwKnown) Grade.NONE else if (l.gwMs == null) Grade.BAD else Limits.router(l.gwMs),
                    ),
                    Hop(
                        Icons.Outlined.SatelliteAlt, "Antenne",
                        when { d == null -> "ikke lest"; !l.dishFresh -> "svarer ikke"; d.outage != null -> d.outage!!.text; else -> T.num(d.pingMs, "ms") },
                        when { d == null -> Grade.NONE; !l.dishFresh || d.outage != null -> Grade.BAD; else -> Limits.ping(d.pingMs) },
                    ),
                    Hop(Icons.Outlined.Public, "Internett", if (down) "svarer ikke" else T.num(l.net, "ms"), if (down) Grade.BAD else Limits.ping(l.net)),
                )
            )
        }

        card("Ping akkurat nå") {
            LineChart(l.pings.map { Pt(it.first, it.second) }, "ms", 15_000, "Ping de siste minuttene", { clock.at(it) }, "Bra under" to 60f)
        }

        card("Trafikk gjennom antennen") {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Tile("Ned", T.num(l.dish?.downMbps, "Mbit/s", 1)); Tile("Opp", T.num(l.dish?.upMbps, "Mbit/s", 1))
            }
            Note("Det hele huset bruker akkurat nå. Kjør en fartstest for å se hva linja kan gi.")
        }

        card("Siste døgn") {
            val s = sum
            if (s == null || !s.enough) Note("Kommer når det er målt i minst ti minutter.")
            else {
                Fact("Oppetid", T.uptime(s.uptimePct), Limits.uptime(s.uptimePct))
                Fact("Brudd på linja", if (s.outages.isEmpty()) "ingen" else "${s.outages.size}, ${T.duration(s.downtimeMs)}")
                Fact("Pakketap", T.num(s.lossPct, "%", 1), Limits.loss(s.lossPct))
                Fact("Målt", "${T.num(s.coveragePct, "%")} av døgnet")
            }
        }

        SpeedCard(l, m)

        if (!always && !l.demo) card("Følg med hele døgnet") {
            Note("Nå måler appen bare mens den er åpen. Slå på døgnmåling på enheten som står hjemme, helst et nettbrett på lader.")
            Action("Slå på døgnmåling") { setAlways(true) }
        }
    }
}

private fun androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.SpeedCard(l: Live, m: Monitor) = card("Fartstest") {
    val last by dbState(m, l.rev, l.demo, null as Speed?) { it.speeds(0, Long.MAX_VALUE).firstOrNull() }
    if (l.speedPhase != null) {
        Tile(l.speedPhase, T.num(l.speedNow, "Mbit/s"))
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        last?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { Tile("Ned", T.num(it.down, "Mbit/s")); Tile("Opp", T.num(it.up, "Mbit/s")) }
            Note("Målt ${short.at(it.t)}")
        }
        l.speedError?.let { Note(it) }
        Action("Test farten", enabled = l.mode == Mode.OK) { m.speedTest() }
        Note("Én test bruker typisk 200 til 500 MB. Stå nær ruteren, ellers måler du Wi-Fi og ikke Starlink.")
    }
}

// ---------- Brudd ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OutageScreen(l: Live, m: Monitor, pad: PaddingValues) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var shortOnes by rememberSaveable { mutableStateOf(false) }
    val c = LocalContext.current
    val all by dbState(m, l.rev, days to l.demo, emptyList<Outage>()) { System.currentTimeMillis().let { n -> it.outages(n - days * DAY, n) } }
    val events by dbState(m, l.rev, l.demo, emptyList<Event>()) { it.events(30) }
    val app = all.filter { !it.fromDish }
    val merged = all.filter { d -> !d.fromDish || app.none { it.overlaps(d.start, d.end) } }
    val brief = merged.count { it.durationMs < 3000 }
    val list = if (shortOnes) merged else merged.filter { it.durationMs >= 3000 }

    Cards(pad) {
        item(span = StaggeredGridItemSpan.FullLine) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "Siste døgn", 7 to "7 dager", 30 to "30 dager").forEach { (d, n) -> FilterChip(days == d, { days = d }, { Text(n) }) }
                if (brief > 0) FilterChip(shortOnes, { shortOnes = !shortOnes }, { Text("Vis $brief under 3 s") })
            }
        }
        if (list.isEmpty()) card(null, full = true) { Note("Ingen brudd i perioden.") }
        else card("Hvor feilen lå", full = true) {
            val groups = list.groupBy { it.cause }.entries.sortedByDescending { e -> e.value.sumOf { it.durationMs } }
            groups.forEach { (k, v) -> Fact(k.title, "${v.size} brudd, ${T.duration(v.sumOf { it.durationMs })}") }
            Note(groups.first().key.advice)
            Action("Del bruddlogg til Excel", primary = false) { c.share("starlink-brudd.csv", "text/csv", T.csv(list)) }
        }
        items(list, key = { it.id }) { o ->
            Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(16.dp)) {
                Row {
                    Text(o.cause.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(T.duration(o.durationMs), fontWeight = FontWeight.SemiBold)
                }
                Note(T.stamp(o.start) + (if (o.detail.isEmpty()) "" else ", ${o.detail}") + if (o.fromDish) ". Fra antennens egen logg" else "")
            }
        }
        if (events.isNotEmpty()) card("Hendelser på antennen", full = true) {
            events.forEach { Text(it.title, fontWeight = FontWeight.Medium); Note("${short.at(it.t)}. ${it.text}") }
        }
    }
}

// ---------- Antenne ----------

@Composable
fun DishScreen(l: Live, m: Monitor, pad: PaddingValues) {
    val d = l.dish
    val usage by dbState(m, l.rev, l.demo, emptyList<Usage>()) { it.usage(14) }
    Cards(pad) {
        if (d == null) {
            card("Ingen antenne funnet", full = true) {
                Note("Koble enheten til Wi-Fi på Starlink-ruteren. Appen leser antennen på 192.168.100.1, uten innlogging, og kan ikke endre noe på den.")
                if (!l.demo) Action("Se med demotall", primary = false) { m.setDemo(true) }
            }
            return@Cards
        }
        if (!l.dishFresh) card(null, full = true) { Note("Antennen svarer ikke akkurat nå. Tallene under er de siste som ble lest.") }

        card("Sikt mot himmelen") {
            Fact("Hindret", T.num(d.obstructedPct, "%", 2), Limits.obstruction(d.obstructedPct))
            val h = d.obstructionValidS / 3600
            if (h < 12) Note("Kartet er ikke ferdig: antennen har målt i ${T.duration((d.obstructionValidS * 1000).toLong())}. Vent til minst tolv timer før du konkluderer.")
            l.map?.let {
                SkyMap(it)
                Note("Blått er fri sikt, rødt er hindret, tomt er ikke målt." + if (it.northUp) "" else " Antennen oppgir ikke hvor nord er i dette kartet.")
            } ?: Note("Kartet er ikke hentet ennå.")
        }

        card("Monteringshjelp") {
            val a = d.alignment()
            if (a == null) Note("Antennen oppgir ikke ønsket retning.")
            else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TurnDial(a.turn, a.good, Modifier.size(110.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { GradeIcon(if (a.good) Grade.GOOD else Grade.OK); Text(if (a.good) "  Retningen er god" else "  Bør justeres", fontWeight = FontWeight.SemiBold) }
                        Text(if (abs(a.turn) <= 5) "Dreining: ingen nødvendig" else "Drei ${abs(a.turn).roundToInt()}° ${if (a.turn > 0) "med" else "mot"} klokka")
                        Text(if (abs(a.tilt) <= 5) "Helling: ingen nødvendig" else "Pek ${abs(a.tilt).roundToInt()}° ${if (a.tilt > 0) "høyere" else "lavere"}")
                    }
                }
                Note("Sett ovenfra. Oppdateres hvert annet sekund mens du justerer, men antennen kan bruke litt tid på å merke endringen. Inntil 5° avvik regnes som bra her.")
            }
        }

        card("Status") {
            if (d.alerts.isEmpty() && d.blocked == null) Row(verticalAlignment = Alignment.CenterVertically) { GradeIcon(Grade.GOOD); Text("  Ingen varsler fra antennen") }
            d.blocked?.let { Fact("Linja er sperret", it, Grade.BAD) }
            d.alerts.forEach {
                Row(verticalAlignment = Alignment.CenterVertically) { GradeIcon(if (it.serious) Grade.OK else Grade.NONE); Text("  ${it.title}", fontWeight = FontWeight.Medium) }
                Note(it.advice)
            }
            HorizontalDivider()
            d.gpsOk?.let { Fact("GPS", if (it) "${d.gpsSats ?: 0} satellitter" else "ikke funnet", if (it) Grade.GOOD else Grade.OK) }
            if (d.signalLow) Fact("Signal", "svakt", Grade.OK) else d.signalOk?.let { Fact("Signal", if (it) "normalt" else "under det normale", if (it) Grade.GOOD else Grade.OK) }
            d.ethernetMbps?.let { Fact("Kabel til ruter", "$it Mbit/s", if (it >= 1000) Grade.GOOD else Grade.OK) }
            d.uptimeS?.let { Fact("På siden sist omstart", T.duration(it * 1000)) }
            d.bootReason?.let { Fact("Sist startet på grunn av", it) }
        }

        card("Strøm og data") {
            Fact("Strømforbruk siste kvarter", T.num(l.watts, "W"))
            l.watts?.let { Fact("Tilsvarer per måned", T.num(it * 24 * 30 / 1000, "kWh")) }
            if (usage.isEmpty()) Note("Dataforbruk per dag kommer etter noen minutter med måling.")
            else {
                BarChart(
                    usage.reversed().map { Bar("${it.day.dayOfMonth}.", (it.down + it.up) / 1e9f, "${it.day.dayOfMonth}.${it.day.monthValue}: ${T.bytes(it.down)} ned, ${T.bytes(it.up)} opp") },
                    "Dataforbruk per dag i GB",
                )
                Note("GB per dag. Telles bare mens appen måler.")
            }
        }

        card("Om antennen") {
            Fact("Modell", d.hardware.ifEmpty { "ukjent" }); Fact("Programvare", d.software.ifEmpty { "ukjent" }); d.bootCount?.let { Fact("Antall oppstarter", "$it") }
        }
    }
}

// ---------- Statistikk ----------

private class StatData(val sum: Summary, val points: List<Pt>, val hours: List<Bar>, val days: List<Pair<LocalDate, Float?>>)

private fun stats(db: Db, days: Int): StatData {
    val now = System.currentTimeMillis()
    val from = now - days * DAY
    val mm = db.minutes(from, now)
    val zone = ZoneId.systemDefault()
    val step = days * DAY / 240
    val points = mm.groupBy { it.t / step }.map { (k, v) -> Pt(k * step, Summary.median(v.mapNotNull { it.ping })) }.sortedBy { it.t }
    val byHour: Map<Int, List<Minute>> = mm.groupBy { Instant.ofEpochMilli(it.t).atZone(zone).hour }
    val hours = List(24) { h ->
        val v = byHour[h].orEmpty().mapNotNull { it.ping }.takeIf { it.size >= 5 }?.let { Summary.median(it) }
        Bar("%02d".format(h), v, "Kl. %02d: %s".format(h, T.num(v, "ms")))
    }
    val today = LocalDate.now()
    val old = db.minutes(now - 30 * DAY, now)
    val out = db.outages(now - 30 * DAY, now)
    val byDay = old.groupBy { Instant.ofEpochMilli(it.t).atZone(zone).toLocalDate() }
    val cal = (29 downTo 0).map { n ->
        val d = today.minusDays(n.toLong())
        val a = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val b = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val s = Summary.of(a, b, byDay[d].orEmpty(), out.filter { it.start in a..b }, emptyList())
        d to if (s.enough) s.uptimePct else null
    }
    return StatData(load(db, from, now), points, hours, cal)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(l: Live, m: Monitor, pad: PaddingValues) {
    var days by rememberSaveable { mutableIntStateOf(1) }
    var day by remember { mutableStateOf<Pair<LocalDate, Float?>?>(null) }
    val data by dbState(m, l.rev, days to l.demo, null as StatData?) { stats(it, days) }
    val t = LocalTokens.current
    Cards(pad) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "Siste døgn", 7 to "7 dager", 30 to "30 dager").forEach { (d, n) -> FilterChip(days == d, { days = d }, { Text(n) }) }
            }
        }
        val x = data ?: return@Cards
        val s = x.sum
        card("Oppsummert") {
            Fact("Oppetid", T.uptime(s.uptimePct), Limits.uptime(s.uptimePct))
            Fact("Ping, median", T.num(s.ping, "ms"), Limits.ping(s.ping))
            Fact("Jitter, median", T.num(s.jitter, "ms"), Limits.jitter(s.jitter))
            Fact("Pakketap utenom brudd", T.num(s.lossPct, "%", 1), Limits.loss(s.lossPct))
            Fact("Fart ned, median", T.num(s.medianDown, "Mbit/s"))
            Fact("Fart opp, median", T.num(s.medianUp, "Mbit/s"))
            Note("Målt i ${T.duration(s.coveredMs)}, ${T.num(s.coveragePct, "%")} av perioden.")
        }
        card("Ping over tid (ms)") { LineChart(x.points, "ms", days * DAY / 240 * 3, "Ping over tid", { short.at(it) }, "Bra under" to 60f) }
        card("Ping gjennom døgnet (ms)") { BarChart(x.hours, "Median ping for hver time i døgnet") }
        card("Oppetid, siste 30 dager") {
            Note(day?.let { (d, u) -> "${d.dayOfMonth}.${d.monthValue}: ${if (u == null) "for lite målt" else T.uptime(u)}" } ?: "Trykk på en dag for å lese av")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                x.days.forEach { p ->
                    val g = Limits.uptime(p.second)
                    val col = when (g) { Grade.GOOD -> t.good; Grade.OK -> t.warning; Grade.BAD -> t.critical; Grade.NONE -> t.grid }
                    Box(
                        Modifier.size(34.dp).background(col, RoundedCornerShape(4.dp)).clickable { day = p }
                            .semantics { contentDescription = "${p.first.dayOfMonth}.${p.first.monthValue}: ${g.label}" },
                        Alignment.Center,
                    ) { Text("${p.first.dayOfMonth}", style = MaterialTheme.typography.labelMedium, color = if (g == Grade.NONE) t.ink2 else if (g == Grade.OK) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White) }
                }
            }
            Note("Grønt: minst 99,5 %. Gult: minst 99 %. Rødt: lavere. Grått: for lite målt.")
        }
        card("Fartstester") {
            if (s.speeds.isEmpty()) Note("Ingen tester i perioden.")
            s.speeds.take(15).forEach { Fact(short.at(it.t), "${T.num(it.down)} ned, ${T.num(it.up)} opp") }
            if (s.speeds.isNotEmpty()) Note("Mbit/s")
        }
    }
}

// ---------- Test ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrialScreen(l: Live, m: Monitor, pad: PaddingValues) {
    val st = m.settings
    val c = LocalContext.current
    var start by remember { mutableLongStateOf(st.testStart) }
    var hours by remember { mutableIntStateOf(st.testHours) }
    var auto by remember { mutableStateOf(st.autoSpeed) }
    val setAlways = rememberAlwaysOn(m) {}
    val now = System.currentTimeMillis()
    val from = if (l.demo) now - 3 * DAY else start
    val end = from + hours * 3_600_000L
    val data by dbState(m, l.rev, Triple(from / 60_000, hours, l.demo), null as Summary?) { if (from == 0L) null else load(it, from, minOf(System.currentTimeMillis(), end)) }

    Cards(pad) {
        if (from == 0L) {
            card("Test den nye linja", full = true) {
                Note("Start testen når antennen er montert og koblet til. Appen måler hele perioden, og gir deg en rapport med oppetid, ping, fart, sikt og alle brudd.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(24 to "1 døgn", 72 to "3 døgn", 168 to "7 døgn").forEach { (h, n) -> FilterChip(hours == h, { hours = h; st.testHours = h }, { Text(n) }) }
                }
                Toggle("Fartstest natt, dag og kveld", "Tre tester i døgnet. Regn med 0,6 til 1,5 GB per døgn.", auto) { auto = it; st.autoSpeed = it }
                Action("Start testen", enabled = l.dishKnown || st.anyNetwork) { start = System.currentTimeMillis(); st.testStart = start; setAlways(true); m.speedTest() }
                if (!l.dishKnown) Note("Knappen blir aktiv når appen har funnet antennen.")
            }
            card("Slik får du en god test") {
                Note("1. Sett opp Starlink i Starlink-appen først. Den trenger du til oppsettet.")
                Note("2. Bruk Monteringshjelp under Antenne til retningen er god.")
                Note("3. La et nettbrett stå på lader nær ruteren, og start testen der.")
                Note("4. Vent minst tolv timer før du vurderer sikten. Kartet bygges mens satellittene passerer.")
            }
            return@Cards
        }
        val s = data ?: return@Cards
        val done = now >= end
        val v = s.verdict(l.dish?.obstructedPct)
        card(null, full = true) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GradeIcon(v, 40)
                Column {
                    Text(if (done || l.demo) "Resultat: ${v.label.lowercase()}" else "Så langt: ${v.label.lowercase()}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Note(if (done || l.demo) "Testen er ferdig." else "Ferdig ${short.at(end)}.")
                }
            }
            if (!done && !l.demo) LinearProgressIndicator({ (now - from).toFloat() / (end - from) }, Modifier.fillMaxWidth())
            if (s.coveragePct < 80) Note("Bare ${T.num(s.coveragePct, "%")} av perioden er målt. Resultatet er usikkert til dekningen er høyere.")
        }
        card("Målt mot grensene") {
            Fact("Oppetid", T.uptime(s.uptimePct), Limits.uptime(s.uptimePct))
            Fact("Ping", T.num(s.ping, "ms"), Limits.ping(s.ping))
            Fact("Jitter", T.num(s.jitter, "ms"), Limits.jitter(s.jitter))
            Fact("Pakketap", T.num(s.lossPct, "%", 1), Limits.loss(s.lossPct))
            Fact("Sikt hindret", T.num(l.dish?.obstructedPct, "%", 1), Limits.obstruction(l.dish?.obstructedPct))
            Note("Det svakeste punktet avgjør. Bra er 99,5 % oppetid, ping under 60 ms, jitter under 30 ms, og høyst 1 % tap og hindring.")
        }
        card("Holder linja til?") {
            s.fits().forEach { Fact(it.name, it.grade.label.lowercase(), it.grade) }
            Note("Videomøte og film krever minst én fartstest i perioden.")
        }
        card("Brudd og fart") {
            Fact("Brudd på linja", "${s.outages.size}, ${T.duration(s.downtimeMs)}")
            s.outages.maxByOrNull { it.durationMs }?.let { Fact("Lengste", "${T.duration(it.durationMs)}, ${it.cause.title.lowercase()}") }
            Fact("Hjemme, ikke regnet med", "${s.homeOutages.size}")
            Fact("Fart ned, median", T.num(s.medianDown, "Mbit/s")); Fact("Fart opp, median", T.num(s.medianUp, "Mbit/s"))
        }
        card("Rapport") {
            Action("Del rapport") { c.share("starlink-testrapport.txt", "text/plain", (if (l.demo) "DEMOTALL, IKKE EKTE MÅLINGER\n\n" else "") + T.report(s, l.dish, st.name)) }
            Action("Del bruddlogg til Excel", primary = false) { c.share("starlink-brudd.csv", "text/csv", T.csv(s.outages + s.homeOutages + s.dishOnly)) }
            if (!l.demo) {
                var ask by remember { mutableStateOf(false) }
                Action("Avslutt og start på nytt", primary = false) { ask = true }
                if (ask) Confirm("Avslutte testen?", "Målingene beholdes, men perioden nullstilles. Del rapporten først hvis du trenger den.", "Avslutt", { ask = false }) { st.testStart = 0; start = 0 }
            }
        }
    }
}

// ---------- Innstillinger ----------

@Composable
private fun Toggle(title: String, text: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, fontWeight = FontWeight.Medium); Note(text) }
    Switch(on, change)
}

@Composable
private fun Confirm(title: String, text: String, yes: String, close: () -> Unit, run: () -> Unit) = AlertDialog(
    close, { TextButton({ close(); run() }) { Text(yes) } }, dismissButton = { TextButton(close) { Text("Avbryt") } }, title = { Text(title) }, text = { Text(text) },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(l: Live, m: Monitor, pad: PaddingValues, setLook: (Look) -> Unit) {
    var look by remember { mutableStateOf(m.settings.look) }
    val st = m.settings
    var always by remember { mutableStateOf(st.alwaysOn) }
    var any by remember { mutableStateOf(st.anyNetwork) }
    var auto by remember { mutableStateOf(st.autoSpeed) }
    var name by remember { mutableStateOf(st.name) }
    var ask by remember { mutableStateOf(false) }
    val setAlways = rememberAlwaysOn(m) { always = it }
    Cards(pad) {
        card("Måling") {
            Toggle("Mål hele døgnet", "Går videre når appen er lukket og etter omstart. Bruker strøm, så ha enheten på lader.", always, setAlways)
            Toggle("Fartstest natt, dag og kveld", "Regn med 0,6 til 1,5 GB per døgn.", auto) { auto = it; st.autoSpeed = it }
            Toggle("Mål også uten Starlink", "For å sammenligne med linja du har i dag. Slå av igjen når antennen er på plass.", any) { any = it; st.anyNetwork = it }
        }
        card("Utseende") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Look.entries.forEach { FilterChip(look == it, { look = it; setLook(it) }, { Text(it.title) }) } }
        }
        card("Rapport") {
            OutlinedTextField(name, { name = it.take(80); st.name = name }, Modifier.fillMaxWidth(), label = { Text("Navn på rapporten") }, singleLine = true)
        }
        card("Demo") { Toggle("Vis demotall", "Oppdiktede målinger i en egen database. De ekte tallene dine røres ikke.", l.demo) { m.setDemo(it) } }
        card("Personvern") {
            Note("Målingene blir på enheten. Appen har ingen konto, ingen sporing og ingen egen server. Den kobler seg bare til antennen, ruteren, 1.1.1.1 og 8.8.8.8, til Cloudflare når farten testes, og til GitHub for å se etter ny versjon. Serienummer og posisjon leses ikke fra antennen.")
            Action("Slett alle målinger", primary = false) { ask = true }
            if (ask) Confirm("Slette alle målinger?", "Brudd, statistikk og fartstester på denne enheten blir borte for godt.", "Slett", { ask = false }) { m.clearAll() }
        }
    }
}
