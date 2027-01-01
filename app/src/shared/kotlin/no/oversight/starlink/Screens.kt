package no.oversight.starlink

import kotlinx.coroutines.delay
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import no.oversight.starlink.core.DishAlert
import no.oversight.starlink.core.explain
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.Day
import no.oversight.starlink.core.DishReason
import no.oversight.starlink.core.DishStatus
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Lang
import no.oversight.starlink.core.Limits
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.LineLog
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.ObstructionMap
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.Summary
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.weatherNotes
import no.oversight.starlink.core.alignment
import no.oversight.starlink.core.blockedToward
import no.oversight.starlink.core.dome
import no.oversight.starlink.core.obstacle
import kotlin.math.abs
import kotlin.math.roundToInt
import no.oversight.starlink.core.Text as T
import no.oversight.starlink.core.mid
import no.oversight.starlink.core.nowMs
import no.oversight.starlink.core.timeText
import no.oversight.starlink.core.tr

private const val DAY = Day.MS
private val clock = Stamp { "HH:mm:ss" }
private val short = Stamp { tr("d. MMM HH:mm", "d MMM HH:mm") }
private class Stamp(val pattern: () -> String) { fun at(t: Long) = timeText(t, pattern()) }
private fun date(d: Day) = if (Lang.english) timeText(d.startMs(), "d MMM") else "${d.dayOfMonth}.${d.month}"
private const val MAPPED = 12 * 3600 // sekunder før kartet over himmelen er til å stole på

private fun load(db: Db, from: Long, to: Long) = Summary.of(from, to, db.minutes(from, to), db.outages(from, to), db.speeds(from, to), db.weather(from, to), db.checks(from, to))
private fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

// ---------- Nå ----------

/** Kortene på Nå, i rekkefølgen de har på telefon. */
enum class Spot {
    DIAL, SKY, WEATHER, WAY, PING, TRAFFIC, DAY, SPEED, ALWAYS;

    companion object {
        /** Alt på ett skjermbilde. [stretch] tar plassen som er igjen i kolonnen. */
        fun board(has: Set<Spot>): List<List<Spot>> = (
            if (SKY in has) listOf(listOf(DIAL, WAY, TRAFFIC), listOf(SKY, SPEED, DAY), listOf(WEATHER, PING, ALWAYS))
            else listOf(listOf(DIAL, DAY), listOf(WEATHER, PING, ALWAYS), listOf(WAY, TRAFFIC, SPEED))
            ).map { lane -> lane.filter { it in has } }

        val stretch = setOf(DIAL, SKY, PING)

        /** Faste plasser i tre kolonner, så de blir omtrent like høye. Med kuppelen er det ett høyt kort mer. */
        fun lanes(has: Set<Spot>): List<List<Spot>> = when {
            SKY in has -> listOf(listOf(DIAL, WAY, TRAFFIC), listOf(SKY, SPEED, ALWAYS), listOf(WEATHER, PING, DAY))
            WEATHER in has -> listOf(listOf(DIAL, DAY, ALWAYS), listOf(WEATHER, PING), listOf(WAY, TRAFFIC, SPEED))
            else -> listOf(listOf(DIAL, ALWAYS), listOf(PING, DAY), listOf(WAY, TRAFFIC, SPEED))
        }.map { lane -> lane.filter { it in has } }
    }
}

/** Plassen siden har. [room] er høyden på ett skjermbilde, og [shrink] er hvor mye det må krympes for å få plass, som for loggen. */
private data class Page(val wide: Boolean, val room: Dp, val shrink: Float)

@Composable
private fun BoxWithConstraintsScope.page(pad: PaddingValues): Page {
    // Tre kolonner fra samme bredde som rutenettet selv bruker.
    val dir = LocalLayoutDirection.current
    val wide = maxWidth - pad.calculateStartPadding(dir) - pad.calculateEndPadding(dir) - 28.dp >= 330.dp * 3 + 24.dp
    val room = (maxHeight - pad.calculateBottomPadding() - 18.dp).coerceAtMost(860.dp)
    return Page(wide, room, (room / (610.dp * (1 + 0.6f * (LocalDensity.current.fontScale - 1).coerceAtLeast(0f)))).coerceAtMost(1f))
}

private class Card(val title: String?, val action: (@Composable () -> Unit)?, val body: @Composable ColumnScope.() -> Unit)

@Composable
fun NowScreen(l: Live, m: Monitor, pad: PaddingValues) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val sum by dbState(m, l.rev, l.demo, null as Summary?) { nowMs().let { n -> load(it, n - DAY, n) } }
    val sky24 by dbState(m, l.rev, l.demo, emptyList<Weather>()) { nowMs().let { n -> it.weather(n, n + DAY) } }
    var always by remember { mutableStateOf(m.settings.alwaysOn) }
    val setAlways = rememberAlwaysOn(m) { always = it }
    val grade = l.grade()

    val (wide, room, shrink) = page(pad)
    val tight = wide && shrink >= 0.75f && (l.mode == Mode.OK || l.mode == Mode.DOWN)

    val cards = LinkedHashMap<Spot, Card>().apply {
        fun card(spot: Spot, title: String?, action: (@Composable () -> Unit)? = null, body: @Composable ColumnScope.() -> Unit) { put(spot, Card(title, action, body)) }
        fun ColumnScope.rest() = if (tight) Modifier.weight(1f) else Modifier

        card(Spot.DIAL, null) {
            if (l.mode == Mode.OK || l.mode == Mode.DOWN) {
                val line = m.measured(l)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    Icon(if (line == LineKind.STARLINK) Icons.Outlined.SatelliteAlt else Icons.Outlined.Cable, null, Modifier.size(20.dp), tint = LocalTokens.current.series)
                    Text(tr("Måler", "Measuring") + ": " + line.label, color = LocalTokens.current.series, fontWeight = FontWeight.SemiBold)
                }
            }
            when (l.mode) {
                Mode.OK -> Dial(
                    l.ping?.roundToInt()?.toString() ?: "...", "ms ping",
                    when (grade) { Grade.GOOD -> tr("Linja er god", "The line is good"); Grade.OK -> tr("Linja er litt treg", "The line is a bit slow"); Grade.BAD -> tr("Linja er treg", "The line is slow"); Grade.NONE -> tr("Linja er oppe", "The line is up") },
                    sum?.takeIf { it.enough }?.let { "${T.uptime(it.uptimePct)} ${tr("oppetid\nsiste døgn", "uptime\nlast 24 h")}" } ?: "Jitter ${T.num(l.jitter, "ms")}",
                    (l.ping ?: 0f) / 100f, grade, l.pings.size, rest(),
                )
                Mode.DOWN -> {
                    val since = l.outageSince ?: 0
                    Dial(T.duration((l.pings.lastOrNull()?.first ?: since) - since), tr("uten nett", "offline"), tr("Linja er nede", "The line is down"), tr("Siden", "Since") + " ${clock.at(since)}", 1f, Grade.BAD, l.pings.size, rest())
                    Text(tr("Trolig årsak", "Likely cause") + ": ${l.outageCause?.title?.mid() ?: tr("ukjent", "unknown")}", fontWeight = FontWeight.SemiBold)
                    Note(l.outageCause?.advice.orEmpty())
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GradeIcon(Grade.NONE, 36)
                        Text(
                            when (l.mode) {
                                Mode.NO_LAN -> if (l.blocked) tr("Får ikke målt på dette nettet", "Cannot measure on this network") else tr("Ikke på hjemmenettet", "Not on the home network")
                                Mode.NOT_STARLINK -> if (l.dishMissing) tr("Fant ikke antennen", "Dish not found") else tr("Leter etter antennen", "Looking for the dish")
                                else -> tr("Starter", "Starting")
                            },
                            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        )
                    }
                    Note(
                        when {
                            l.blocked -> tr("Android lar ikke appen bruke Wi-Fi direkte. Som regel er en VPN eller reklameblokkering på. Slå den av, eller gi Line Oversight unntak i den.", "Android will not let the app use Wi-Fi directly. Usually a VPN or ad blocker is on. Turn it off, or exclude Line Oversight in it.")
                            l.mode == Mode.NO_LAN -> tr("Koble enheten til Wi-Fi hjemme. Mobilnettet måles ikke.", "Connect this device to your home Wi-Fi. Mobile data is not measured.")
                            l.dishMissing -> tr("Ingen Starlink-antenne svarte på dette nettet, så ingenting lagres. Bruker du egen ruter, kan den stenge for 192.168.100.1.", "No Starlink dish replied on this network, so nothing is saved. If you use your own router, it may block 192.168.100.1.")
                            else -> tr("Tar noen sekunder.", "This takes a few seconds.")
                        }
                    )
                    if (l.mode == Mode.NOT_STARLINK && l.dishMissing) Action(tr("Mål dette nettet likevel", "Measure this network anyway"), primary = false) { m.settings.anyNetwork = true }
                    if (!l.demo && (l.mode == Mode.NO_LAN || l.dishMissing)) Action(tr("Prøv appen med demotall", "Try the app with demo data"), primary = false) { m.setDemo(true) }
                }
            }
        }

        val sky = l.map
        val dish = l.dish
        if (sky != null && dish != null) card(Spot.SKY, tr("Himmelen over antennen", "The sky above the dish"), { SkyHelp(sky, dish) }) {
            SkyDome(sky, dish, l.dishFresh, rest(), tight)
            val side = remember(sky, Lang.english) { sky.blockedToward() }
            val early = dish.obstructionValidS < MAPPED
            Fact(
                (if (early) tr("Hindret så langt", "Obstructed so far") else tr("Hindret", "Obstructed")) + if (side == null) "" else tr(", mest mot $side", ", mostly to the $side"),
                T.num(dish.obstructedPct, "%", 1), Limits.obstruction(dish.obstructedPct),
            )
        }

        if (l.demo || m.settings.weather != false) card(Spot.WEATHER, tr("Været", "Weather")) { WeatherBody(l, m, sky24) }

        card(Spot.WAY, tr("Veien ut", "The way out")) {
            val down = l.mode == Mode.DOWN
            val d = l.dish
            // iOS gir ikke apper signalstyrken. Der bedømmes Wi-Fi etter hvor raskt ruteren svarer, for det svaret går over Wi-Fi.
            val rssi = l.lan?.rssi ?: if (l.demo) -52 else null
            Path(
                listOf(
                    if (l.lan?.wifi == false) Hop(Icons.Outlined.Cable, tr("Kabel", "Cable"), tr("tilkoblet", "connected"), Grade.GOOD)
                    else Hop(Icons.Outlined.Wifi, "Wi-Fi", rssi?.let { "$it dBm" } ?: if (l.lan != null && !BACKGROUND) tr("tilkoblet", "connected") else tr("ikke målt", "no data"),
                        if (rssi == null && !BACKGROUND && l.lan != null) Limits.router(l.gwMs) else Limits.high(rssi?.toFloat(), -65f, -75f)),
                    Hop(
                        Icons.Outlined.Router, tr("Ruter", "Router"), if (!l.gwKnown) tr("ikke målt", "no data") else l.gwMs?.let { T.num(it, "ms") } ?: tr("svarer ikke", "no reply"),
                        if (!l.gwKnown) Grade.NONE else if (l.gwMs == null) Grade.BAD else Limits.router(l.gwMs),
                    ),
                    Hop(
                        Icons.Outlined.SatelliteAlt, tr("Antenne", "Dish"),
                        when { d == null -> tr("ikke lest", "not read"); !l.dishFresh -> tr("svarer ikke", "no reply"); d.outage != null -> d.outage!!.text; else -> T.num(d.pingMs, "ms") },
                        when { d == null -> Grade.NONE; !l.dishFresh || d.outage != null -> Grade.BAD; else -> Limits.ping(d.pingMs) },
                    ),
                    Hop(Icons.Outlined.Public, tr("Internett", "Internet"), if (down) tr("svarer ikke", "no reply") else T.num(l.net, "ms"), if (down) Grade.BAD else Limits.ping(l.net)),
                )
            )
        }

        card(Spot.PING, tr("Ping akkurat nå", "Ping right now")) {
            LineChart(l.pings.map { Pt(it.first, it.second) }, "ms", 15_000, tr("Ping de siste minuttene", "Ping over the last few minutes"), { clock.at(it) }, tr("Bra under", "Good below") to 60f, rest(), tight)
        }

        card(Spot.TRAFFIC, tr("Trafikk gjennom antennen", "Traffic through the dish")) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Tile(tr("Ned", "Down"), T.num(l.dish?.downMbps, "Mbit/s", 1)); Tile(tr("Opp", "Up"), T.num(l.dish?.upMbps, "Mbit/s", 1))
            }
            if (!tight) Note(tr("Det hele huset bruker akkurat nå. Kjør en fartstest for å se hva linja kan gi.", "What the whole house is using right now. Run a speed test to see what the line can deliver."))
        }

        card(Spot.DAY, tr("Siste døgn", "Last 24 hours")) {
            val s = sum
            if (s == null || !s.enough) Note(tr("Kommer når det er målt i minst ti minutter.", "Appears after at least ten minutes of measuring."))
            else {
                if (!tight) Fact(tr("Oppetid", "Uptime"), T.uptime(s.uptimePct), Limits.uptime(s.uptimePct))
                Fact(tr("Brudd på linja", "Line outages"), if (s.outages.isEmpty()) tr("ingen", "none") else "${s.outages.size}, ${T.duration(s.downtimeMs)}")
                Fact(tr("Pakketap", "Packet loss"), T.num(s.lossPct, "%", 1), Limits.loss(s.lossPct))
                Fact(tr("Målt", "Measured"), "${T.num(s.coveragePct, "%")} ${tr("av døgnet", "of the day")}")
            }
        }

        card(Spot.SPEED, tr("Fartstest", "Speed test"), if (!tight) null else ({
            Button({ m.speedTest() }, enabled = l.mode == Mode.OK && l.speedPhase == null, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(tr("Test farten", "Test the speed"), maxLines = 1) }
        })) { SpeedBody(l, m, tight = tight) }

        if (!always && !l.demo) card(Spot.ALWAYS, tr("Følg med hele døgnet", "Watch around the clock")) {
            if (!BACKGROUND) {
                if (!tight) Note(tr("iPhone og iPad måler fast bare mens appen er framme. Ellers tas korte stikkprøver når iOS slipper til. Hold skjermen på og la enheten stå på lader med appen åpen, så går målingen videre.", "iPhone and iPad measure continuously only while the app is on screen. Otherwise short checks run when iOS allows. Keep the screen on and leave the device charging with the app open, and measuring continues."))
                Action(tr("Hold skjermen på", "Keep the screen on")) { setAlways(true) }
                return@card
            }
            if (!tight) Note(tr("Nå måler appen bare mens den er åpen. Slå på døgnmåling på enheten som står hjemme, helst et nettbrett på lader.", "The app now measures only while it is open. Turn on 24/7 measuring on the device that stays at home, ideally a tablet on its charger."))
            Action(tr("Slå på døgnmåling", "Turn on 24/7 measuring")) { setAlways(true) }
        }
    }

    Cards(pad) {
        if (tight) item(span = StaggeredGridItemSpan.FullLine) {
            val real = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(real.density * shrink, real.fontScale)) {
                Row(Modifier.height(room / shrink), Arrangement.spacedBy(12.dp)) {
                    Spot.board(cards.keys).forEach { lane ->
                        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(12.dp)) {
                            lane.forEach { spot -> key(spot) { cards.getValue(spot).let { GlassCard(it.title, if (spot in Spot.stretch) Modifier.weight(1f) else Modifier, true, it.action, it.body) } } }
                        }
                    }
                }
            }
        }
        else if (wide) item(span = StaggeredGridItemSpan.FullLine) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Spot.lanes(cards.keys).forEach { lane ->
                    Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { lane.forEach { spot -> key(spot) { cards.getValue(spot).let { GlassCard(it.title, action = it.action, body = it.body) } } } }
                }
            }
        }
        else cards.values.forEach { card(it.title, action = it.action, body = it.body) }
    }
}

/** Forklaringen til kuppelen. Ligger bak en knapp, så kortet holder seg lite. */
@Composable
private fun SkyHelp(sky: ObstructionMap, dish: DishStatus, map: Boolean = false) {
    var show by remember { mutableStateOf(false) }
    IconButton({ show = true }, Modifier.size(32.dp)) { Icon(Icons.AutoMirrored.Outlined.HelpOutline, tr("Forklar kuppelen", "Explain the dome"), Modifier.size(22.dp), tint = LocalTokens.current.ink2) }
    if (show) AlertDialog(
        { show = false }, { TextButton({ show = false }) { Text(tr("Lukk", "Close")) } }, title = { Text(tr("Himmelen over antennen", "The sky above the dish")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DomeNote(sky, dish)
                if (map) Note(tr("Himmelkartet viser det samme sett rett ovenfra, med nord øverst. Midten er rett opp, og ringene er 60° og 30° over horisonten. Det lyse feltet er dit antennen peker. Grått er ikke kartlagt, og noe av himmelen lavt bak antennen kan forbli grått.", "The sky map shows the same from straight above, with north at the top. The centre is straight up, and the rings are 60° and 30° above the horizon. The bright area is where the dish points. Grey is not mapped, and some of the sky low behind the dish may stay grey.") + if (sky.northUp) "" else tr(" Antennen oppgir ikke hvor nord er i dette kartet.", " The dish does not say where north is on this map."))
                if (dish.obstructionValidS < MAPPED) Note(tr("Kuppelen fylles ut mens antennen kartlegger himmelen. Vent til minst tolv timer før du konkluderer.", "The dome fills in while the dish maps the sky. Wait at least twelve hours before you conclude."))
            }
        },
    )
}

@Composable
private fun ColumnScope.SpeedBody(l: Live, m: Monitor, since: Long = 0, tight: Boolean = false) {
    val last by dbState(m, l.rev, l.demo to since, null as Speed?) { it.speeds(since, Long.MAX_VALUE).firstOrNull() }
    if (l.speedPhase != null) {
        Tile(l.speedPhase, T.num(l.speedNow, "Mbit/s"))
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        last?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { Tile(tr("Ned", "Down"), T.num(it.down, "Mbit/s")); Tile(tr("Opp", "Up"), T.num(it.up, "Mbit/s")) }
            if (!tight) Note(tr("Målt", "Measured") + " ${short.at(it.t)}")
        }
        if (tight) {
            Text(
                l.speedError ?: ((last?.let { tr("Målt", "Measured") + " ${short.at(it.t)}. " } ?: "") + tr("En test bruker 200 til 500 MB.", "One test uses 200 to 500 MB.")),
                color = LocalTokens.current.ink2, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            return
        }
        l.speedError?.let { Note(it) }
        Action(tr("Test farten", "Test the speed"), enabled = l.mode == Mode.OK) { m.speedTest() }
        Note(tr("Én test bruker typisk 200 til 500 MB. Stå nær ruteren, ellers måler du Wi-Fi og ikke Starlink.", "One test typically uses 200 to 500 MB. Stay near the router, or you will measure Wi-Fi rather than Starlink."))
    }
}

// ---------- Brudd ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OutageScreen(l: Live, m: Monitor, pad: PaddingValues) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var shortOnes by rememberSaveable { mutableStateOf(false) }
    val share = rememberShare()
    val all by dbState(m, l.rev, days to l.demo, emptyList<Outage>()) { nowMs().let { n -> it.outages(n - days * DAY, n) } }
    val events by dbState(m, l.rev, l.demo, emptyList<Event>()) { it.events(200).withoutRepeats().take(30) }
    val app = all.filter { !it.fromDish }
    val merged = all.filter { d -> !d.fromDish || app.none { it.overlaps(d.start, d.end) } }
    val brief = merged.count { it.durationMs < 3000 }
    val list = if (shortOnes) merged else merged.filter { it.durationMs >= 3000 }

    Cards(pad) {
        item(span = StaggeredGridItemSpan.FullLine) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to tr("Siste døgn", "Last 24 h"), 7 to tr("7 dager", "7 days"), 30 to tr("30 dager", "30 days")).forEach { (d, n) -> FilterChip(days == d, { days = d }, { Text(n) }) }
                if (brief > 0) FilterChip(shortOnes, { shortOnes = !shortOnes }, { Text(tr("Vis $brief under 3 s", "Show $brief under 3 s")) })
            }
        }
        if (list.isEmpty()) card(null, full = true) { Note(tr("Ingen brudd i perioden.", "No outages in this period.")) }
        else card(tr("Hvor feilen lå", "Where the fault was"), full = true) {
            val groups = list.groupBy { it.title }.entries.sortedByDescending { e -> e.value.sumOf { it.durationMs } }
            groups.forEach { (k, v) -> Fact(k, "${tr("${v.size} brudd", plural(v.size, "outage", "outages"))}, ${T.duration(v.sumOf { it.durationMs })}") }
            Note(groups.first().value.first().advice)
            Action(tr("Del bruddlogg til Excel", "Share outage log for Excel"), primary = false) { share(tr("starlink-brudd.csv", "starlink-outages.csv"), "text/csv", T.csv(list)) }
        }
        items(list, key = { it.id }) { o ->
            Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(16.dp)) {
                Row {
                    Text(o.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(T.duration(o.durationMs), fontWeight = FontWeight.SemiBold)
                }
                Note(T.stamp(o.start) + (if (o.detail.isEmpty() || o.updated) "" else ", ${DishReason.show(o.detail)}") + if (o.fromDish) tr(". Fra antennens egen logg", ". From the dish's own log") else "")
            }
        }
        if (events.isNotEmpty()) card(tr("Hendelser på antennen", "Dish events"), full = true) {
            events.forEach { Text(it.title.text, fontWeight = FontWeight.Medium); Note("${short.at(it.t)}. ${it.text.text}") }
        }
    }
}

// ---------- Antenne ----------

@Composable
fun DishScreen(l: Live, m: Monitor, pad: PaddingValues) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val d = l.dish
    val usage by dbState(m, l.rev, l.demo, emptyList<Usage>()) { it.usage(14) }
    val weather by dbState(m, l.rev, l.demo, null as Weather?) { it.weatherNow() }
    if (d == null) {
        Cards(pad) { card(tr("Ingen antenne funnet", "No dish found"), full = true) {
                Note(tr("Koble enheten til Wi-Fi på Starlink-ruteren. Appen leser antennen på 192.168.100.1, uten innlogging, og kan ikke endre noe på den.", "Connect this device to the Starlink router's Wi-Fi. The app reads the dish at 192.168.100.1 without logging in, and cannot change anything on it."))
                if (!l.demo) Action(tr("Se med demotall", "View with demo data"), primary = false) { m.setDemo(true) }
        } }
        return@BoxWithConstraints
    }
    val (wide, room, shrink) = page(pad)
    val tight = wide && shrink >= 0.75f

    val cards = LinkedHashMap<String, Card>().apply {
        fun card(title: String, action: (@Composable () -> Unit)? = null, body: @Composable ColumnScope.() -> Unit) { put(title, Card(title, action, body)) }
        card(tr("Sikt mot himmelen", "View of the sky"), l.map?.let { { SkyHelp(it, d, true) } }) {
            Fact(tr("Hindret", "Obstructed"), T.num(d.obstructedPct, "%", 2), Limits.obstruction(d.obstructedPct))
            if (d.obstructionValidS < MAPPED) Fact(tr("Kartlagt så langt", "Mapped so far"), T.duration((d.obstructionValidS * 1000).toLong()) + tr(" av 12 t", " of 12 h"))
            l.map?.let {
                // Kuppelen og kartet deler plassen som er igjen likt.
                SkyDome(it, d, l.dishFresh, if (tight) Modifier.weight(1f) else Modifier, tight)
                Text(tr("Himmelkart", "Sky map"), fontWeight = FontWeight.Medium)
                val far = remember(it, Lang.english) { it.obstacle() }
                Note(
                    when {
                        far != null -> tr("Mest hindret mot ${far.side}, rundt ${far.height}° over horisonten.", "Mostly obstructed to the ${far.side}, about ${far.height}° above the horizon.")
                        remember(it) { it.dome().any { p -> p.blocked } } -> tr("Hindringer er vist i rødt.", "Obstructions are shown in red.")
                        d.obstructionValidS < MAPPED -> tr("Ingen hindringer funnet så langt.", "No obstructions found so far.")
                        else -> tr("Fri sikt der antennen har målt.", "Clear view wherever the dish has measured.")
                    }
                )
                if (tight) Box(Modifier.weight(1.1f).fillMaxWidth(), Alignment.Center) { SkyMap(it, d, l.dishFresh, Modifier) } else SkyMap(it, d, l.dishFresh)
                SkyKey()
            } ?: Note(tr("Kartet er ikke hentet ennå.", "The map has not been fetched yet."))
        }

        card(tr("Monteringshjelp", "Mounting aid")) {
            val a = d.alignment()
            if (a == null) Note(tr("Antennen oppgir ikke ønsket retning.", "The dish does not give a preferred direction."))
            else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TurnDial(a.turn, a.good, Modifier.size(110.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { GradeIcon(if (a.good) Grade.GOOD else Grade.OK); Text(if (a.good) tr("  Retningen er god", "  Direction is good") else if (d.obstructionValidS < MAPPED) tr("  Antennen kalibreres", "  The dish is calibrating") else tr("  Kan finjusteres", "  Can be fine-tuned"), fontWeight = FontWeight.SemiBold) }
                        Text(if (a.good || abs(a.turn) <= 5) tr("Dreining: ingen nødvendig", "Rotation: none needed") else tr("Drei", "Turn") + " ${abs(a.turn).roundToInt()}° ${if (a.turn > 0) tr("med klokka", "clockwise") else tr("mot klokka", "anticlockwise")}")
                        Text(if (a.good || abs(a.tilt) <= 5) tr("Helling: ingen nødvendig", "Tilt: none needed") else tr("Pek", "Point") + " ${abs(a.tilt).roundToInt()}° ${if (a.tilt > 0) tr("høyere", "higher") else tr("lavere", "lower")}")
                    }
                }
                Fact(tr("Avvik på himmelen", "Off in the sky"), T.num(a.off, "", 1) + "°", if (a.good) Grade.GOOD else Grade.OK)
                Note(tr("Sett ovenfra. Følger med mens du justerer, men antennen kan bruke litt tid på å merke endringen. Inntil 5° regnes som bra i denne appen.", "Seen from above. Follows along while you adjust, but the dish may take a moment to notice the change. Up to 5° counts as good in this app."))
                if (!a.good) Note(tr("Sier Starlink-appen at retningen er riktig, gjelder den. Vent til kalibreringen er ferdig før du flytter antennen.", "If the Starlink app says the direction is right, go by that. Wait until calibration is finished before you move the dish."))
            }
        }

        card("Status") {
            if (d.alerts.isEmpty() && d.blocked == null) Row(verticalAlignment = Alignment.CenterVertically) { GradeIcon(Grade.GOOD); Text(tr("  Ingen varsler fra antennen", "  No alerts from the dish")) }
            d.blocked?.let { Fact(tr("Linja er sperret", "The line is blocked"), it.text, Grade.BAD) }
            d.alerts.forEach {
                val (name, help) = it.explain(weather)
                Row(verticalAlignment = Alignment.CenterVertically) { GradeIcon(if (it.serious && name == it.names) Grade.OK else Grade.NONE); Text("  ${name.text}", fontWeight = FontWeight.Medium) }
                Note(help.text)
            }
            HorizontalDivider()
            d.gpsOk?.let { Fact("GPS", if (it) "${d.gpsSats ?: 0} ${tr("satellitter", "satellites")}" else tr("ikke funnet", "not found"), if (it) Grade.GOOD else Grade.OK) }
            if (d.signalLow) Fact("Signal", tr("svakt", "weak"), Grade.OK)
            else if (DishAlert.LOW_SIGNAL in d.alerts) Fact("Signal", tr("svakere enn ventet", "weaker than expected"), Grade.OK)
            else d.signalOk?.let { Fact("Signal", if (it) tr("normalt", "normal") else tr("under det normale", "below normal"), if (it) Grade.GOOD else Grade.OK) }
            d.ethernetMbps?.let { Fact(tr("Kabel til ruter", "Cable to router"), "$it Mbit/s", if (it >= 1000) Grade.GOOD else Grade.OK) }
            d.uptimeS?.let { Fact(tr("På siden sist omstart", "Up since last restart"), T.duration(it * 1000)) }
            d.bootReason?.let { Fact(tr("Sist startet på grunn av", "Last restarted because of"), it.text) }
        }

        card(tr("Strøm og data", "Power and data")) {
            Fact(tr("Strømforbruk siste kvarter", "Power use, last 15 minutes"), T.num(l.watts, "W"))
            l.watts?.let { Fact(tr("Tilsvarer per måned", "Equals per month"), T.num(it * 24 * 30 / 1000, "kWh")) }
            if (usage.isEmpty()) Note(tr("Dataforbruk per dag kommer etter noen minutter med måling.", "Data use per day appears after a few minutes of measuring."))
            else {
                BarChart(
                    usage.reversed().map { Bar("${it.day.dayOfMonth}${tr(".", "")}", (it.down + it.up) / 1e9f, "${date(it.day)}: ${T.bytes(it.down)} ${tr("ned", "down")}, ${T.bytes(it.up)} ${tr("opp", "up")}") },
                    tr("Dataforbruk per dag i GB", "Data use per day in GB"),
                )
                Note(tr("GB per dag. Telles bare mens appen måler.", "GB per day. Counted only while the app is measuring."))
            }
        }

        card(tr("Om antennen", "About the dish")) {
            Fact(tr("Modell", "Model"), d.hardware.ifEmpty { tr("ukjent", "unknown") }); Fact(tr("Programvare", "Software"), d.software.ifEmpty { tr("ukjent", "unknown") }); d.bootCount?.let { Fact(tr("Antall oppstarter", "Number of restarts"), "$it") }
        }
    }

    Cards(pad) {
        if (!l.dishFresh) card(null, full = true) { Note(tr("Antennen svarer ikke akkurat nå. Tallene under er de siste som ble lest.", "The dish is not replying right now. The figures below are the last ones read.")) }
        if (tight) item(span = StaggeredGridItemSpan.FullLine) {
            val real = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(real.density * shrink, real.fontScale)) {
                // Bare sikten har fast høyde. Mange varsler fra antennen kan gjøre de andre kolonnene lengre, og da kan siden rulles.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val all = cards.values.toList()
                    listOf(listOf(0), listOf(1, 3), listOf(2, 4)).forEach { lane ->
                        Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                            lane.forEach { i -> all[i].let { GlassCard(it.title, if (i == 0) Modifier.height(room / shrink) else Modifier, true, it.action, it.body) } }
                        }
                    }
                }
            }
        }
        else cards.values.forEach { card(it.title, action = it.action, body = it.body) }
    }
}

// ---------- Statistikk ----------

private class StatData(val sum: Summary, val points: List<Pt>, val hours: List<Bar>, val days: List<Pair<Day, Float?>>)

private fun stats(db: Db, days: Int): StatData {
    val now = nowMs()
    val from = now - days * DAY
    val mm = db.minutes(from, now)
    val step = days * DAY / 240
    val points = mm.groupBy { it.t / step }.map { (k, v) -> Pt(k * step, Summary.median(v.mapNotNull { it.ping })) }.sortedBy { it.t }
    val byHour: Map<Int, List<Minute>> = mm.groupBy { Day.hour(it.t) }
    val hours = List(24) { h ->
        val v = byHour[h].orEmpty().mapNotNull { it.ping }.takeIf { it.size >= 5 }?.let { Summary.median(it) }
        val hh = "$h".padStart(2, '0')
        Bar(hh, v, tr("Kl. $hh", "$hh:00") + ": ${T.num(v, "ms")}")
    }
    val today = Day.of(now)
    val old = db.minutes(now - 30 * DAY, now)
    val out = db.outages(now - 30 * DAY, now)
    val byDay = old.groupBy { Day.of(it.t) }
    val cal = (29 downTo 0).map { n ->
        val d = today - n
        val a = d.startMs()
        val b = (d + 1).startMs() - 1
        val s = Summary.of(a, b, byDay[d].orEmpty(), out.filter { it.start in a..b }, emptyList())
        d to if (s.enough) s.uptimePct else null
    }
    return StatData(load(db, from, now), points, hours, cal)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(l: Live, m: Monitor, pad: PaddingValues) {
    var days by rememberSaveable { mutableIntStateOf(1) }
    var day by remember { mutableStateOf<Pair<Day, Float?>?>(null) }
    val data by dbState(m, l.rev, days to l.demo, null as StatData?) { stats(it, days) }
    val t = LocalTokens.current
    Cards(pad) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to tr("Siste døgn", "Last 24 h"), 7 to tr("7 dager", "7 days"), 30 to tr("30 dager", "30 days")).forEach { (d, n) -> FilterChip(days == d, { days = d }, { Text(n) }) }
            }
        }
        val x = data ?: return@Cards
        val s = x.sum
        card(tr("Oppsummert", "Summary")) {
            Fact(tr("Oppetid", "Uptime"), T.uptime(s.uptimePct), Limits.uptime(s.uptimePct))
            Fact("Ping, median", T.num(s.ping, "ms"), Limits.ping(s.ping))
            Fact("Jitter, median", T.num(s.jitter, "ms"), Limits.jitter(s.jitter))
            Fact(tr("Pakketap utenom brudd", "Packet loss outside outages"), T.num(s.lossPct, "%", 1), Limits.loss(s.lossPct))
            Fact(tr("Fart ned, median", "Download, median"), T.num(s.medianDown, "Mbit/s"))
            Fact(tr("Fart opp, median", "Upload, median"), T.num(s.medianUp, "Mbit/s"))
            Note(tr("Målt i ${T.duration(s.coveredMs)}, ${T.num(s.coveragePct, "%")} av perioden.", "Measured for ${T.duration(s.coveredMs)}, ${T.num(s.coveragePct, "%")} of the period."))
            if (s.checks > 0) Note(T.checks(s.checks))
        }
        card(tr("Ping over tid (ms)", "Ping over time (ms)")) { LineChart(x.points, "ms", days * DAY / 240 * 3, tr("Ping over tid", "Ping over time"), { short.at(it) }, tr("Bra under", "Good below") to 60f) }
        card(tr("Ping gjennom døgnet (ms)", "Ping by hour of day (ms)")) { BarChart(x.hours, tr("Median ping for hver time i døgnet", "Median ping for each hour of the day")) }
        card(tr("Oppetid, siste 30 dager", "Uptime, last 30 days")) {
            Note(day?.let { (d, u) -> "${date(d)}: ${if (u == null) tr("for lite målt", "not enough data") else T.uptime(u)}" } ?: tr("Trykk på en dag for å lese av", "Tap a day to read its value"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                x.days.forEach { p ->
                    val g = Limits.uptime(p.second)
                    val col = when (g) { Grade.GOOD -> t.good; Grade.OK -> t.warning; Grade.BAD -> t.critical; Grade.NONE -> t.grid }
                    Box(
                        Modifier.size(34.dp).background(col, RoundedCornerShape(4.dp)).clickable { day = p }
                            .semantics { contentDescription = "${date(p.first)}: ${g.label}" },
                        Alignment.Center,
                    ) { Text("${p.first.dayOfMonth}", style = MaterialTheme.typography.labelMedium, color = if (g == Grade.NONE) t.ink2 else if (g == Grade.OK) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White) }
                }
            }
            Note(tr("Grønt: minst 99,5 %. Gult: minst 99 %. Rødt: lavere. Grått: for lite målt.", "Green: at least 99.5%. Yellow: at least 99%. Red: lower. Grey: not enough data."))
        }
        card(tr("Fartstester", "Speed tests")) {
            if (s.speeds.isEmpty()) Note(tr("Ingen tester i perioden.", "No tests in this period."))
            s.speeds.take(15).forEach { Fact(short.at(it.t), "${T.num(it.down)} ${tr("ned", "down")}, ${T.num(it.up)} ${tr("opp", "up")}") }
            if (s.speeds.isNotEmpty()) Note("Mbit/s")
        }
    }
}

// ---------- Logg ----------

private class LogData(val now: Summary?, val points: List<Pt>, val step: Long, val day: Summary, val old: List<Pair<LineLog, Summary>>)

/** Navn, valg og start står samlet, og rapporten hentes ut samme sted. Med [board] vises loggen som går på ett bilde i den høyden, krympet med [shrink]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogScreen(l: Live, m: Monitor, pad: PaddingValues, board: Dp? = null, shrink: Float = 1f, bar: @Composable () -> Unit = {}) {
    val st = m.settings
    val share = rememberShare()
    var name by remember(l.rev) { mutableStateOf(st.name) }
    var by by remember { mutableStateOf(st.by) }
    var hours by remember { mutableIntStateOf(st.testHours) }
    var auto by remember { mutableStateOf(st.autoSpeed) }
    var any by remember { mutableStateOf(st.anyNetwork) }
    var line by remember(l.rev, l.dishKnown, name) { mutableStateOf(m.kind(l)) }
    val setLine = { k: LineKind -> line = k; st.line = k }
    var picked by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val setAlways = rememberAlwaysOn(m) {}
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val saveText = rememberSaver("text/plain")
    val saveCsv = rememberSaver("text/csv")
    val now = nowMs()
    val running = l.demo || st.testStart > 0
    val log = if (l.demo) LineLog("Starlink", now - 3 * DAY, now, l.dish?.obstructedPct, "demo") else m.current(l, now)
    val old = remember(l.rev, l.demo) { if (l.demo) listOf(LineLog("Fiber", now - 7 * DAY, now - 4 * DAY)) else st.logs }
    val data by dbState(m, l.rev, listOf(running, old, l.demo, board != null), null as LogData?) { db ->
        val n = nowMs()
        val to = minOf(n, maxOf(log.end, log.start))
        val step = maxOf((to - log.start) / 240, 60_000L)
        val points = if (running && board != null) db.minutes(log.start, to).groupBy { it.t / step }.map { (k, v) -> Pt(k * step, Summary.median(v.mapNotNull { it.ping })) }.sortedBy { it.t } else emptyList()
        LogData(if (running) load(db, log.start, to) else null, points, step, load(db, n - DAY, n), old.map { it to load(db, it.start, it.end) })
    }

    // Når skjermen bytter innhold, gir Android fokus til første felt og åpner tastaturet over knappene.
    // Overskriften tar derfor fokus, og tastaturet lukkes også om det kommer litt etter.
    val top = remember { FocusRequester() }
    LaunchedEffect(running, data?.now != null) {
        focus.clearFocus()
        if (running && data?.now != null) repeat(5) { runCatching { top.requestFocus() }; keyboard?.hide(); delay(200) } else keyboard?.hide()
    }

    val demo = if (l.demo) tr("DEMOTALL, IKKE EKTE MÅLINGER", "DEMO DATA, NOT REAL MEASUREMENTS") + "\n\n" else ""
    val kind = tr("linjerapport", "line-report")
    fun csv(s: Summary) = T.csv(s.outages + s.homeOutages + s.dishOnly)
    fun report(g: LineLog, s: Summary) = demo + T.report(s, g, by)

    Cards(pad) {
        val d = data
        if (!running) card(tr("Ny logg", "New log"), full = true) {
            Note(tr("Gi loggen navn etter linja du måler, for eksempel Fiber eller Starlink. Rapporten får samme navn, og hentes ut her.", "Name the log after the line you are measuring, for example Fibre or Starlink. The report gets the same name, and you get it from here."))
            NameField(tr("Navn på logg og rapport", "Name of log and report"), name, m.defaultName(l)) { name = it; st.name = it }
            NameField(tr("Utarbeidet av (valgfritt)", "Prepared by (optional)"), by) { by = it; st.by = it }
            LineChoice(line, l, false, setLine)
            LogChoices(hours, 0, auto, false, { hours = it; st.testHours = it }) { auto = it; st.autoSpeed = it }
            if (!l.dishKnown) Toggle(tr("Mål også uten Starlink", "Measure without Starlink too"), tr("Må være på for å logge fiber eller en annen linje.", "Must be on to log fibre or another line."), any) { any = it; st.anyNetwork = it }
            Action(tr("Start logging", "Start logging"), enabled = l.dishKnown || any) { focus.clearFocus(); keyboard?.hide(); m.startLog(); setAlways(true) }
            Note(
                if (!BACKGROUND && (l.dishKnown || any)) tr("Målingen går så lenge appen er framme. Skjermen holdes på, så sett enheten på lader. En fartstest kjøres med en gang.", "Measuring runs as long as the app is on screen. The screen stays on, so keep the device charging. A speed test runs right away.")
                else if (l.dishKnown || any) tr("Målingen går hele døgnet, også når appen er lukket. En fartstest kjøres med en gang.", "Measuring runs around the clock, also when the app is closed. A speed test runs right away.")
                else tr("Knappen blir aktiv når appen har funnet antennen, eller når du måler uten Starlink.", "The button becomes active once the app has found the dish, or when you measure without Starlink."),
            )
        }

        val s = d?.now
        val period = tr("Logger siden", "Logging since") + " ${short.at(log.start)}. " + tr("Ferdig", "Finishes") + " ${short.at(if (l.demo) now else log.start + hours * 3_600_000L)}."
        val testing = tr("Tester", "Testing") + ": " + (if (l.demo) log.kind else line).label
        val options: @Composable ColumnScope.() -> Unit = {
            if (board == null) Note(tr("Gjelder loggen som går. Du kan endre dem underveis uten å starte på nytt.", "For the log that is running. You can change them along the way without starting over."))
            LineChoice(line, l, board != null, setLine)
            LogChoices(hours, now - log.start, auto, board != null, { hours = it; st.testHours = it }) { auto = it; st.autoSpeed = it }
            if (!l.dishKnown) Fact(tr("Mål også uten Starlink", "Measure without Starlink too"), if (st.anyNetwork) tr("på", "on") else tr("av", "off"))
        }
        if (running && s != null && board != null) item(span = StaggeredGridItemSpan.FullLine) {
            val real = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(real.density * shrink, real.fontScale)) { LogBoard(
                board / shrink, l, log, testing, period, if (l.demo) null else (now - log.start).toFloat() / (hours * 3_600_000L), s, d.points, d.step, { short.at(it) }, top,
                bar, { m.speedTest() }, options.takeIf { !l.demo },
            ) {
                val file = T.fileName(kind, log.name, now, "txt")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!l.demo) NameField(tr("Navn", "Name"), name, m.defaultName(l), Modifier.weight(1.4f)) { name = it; st.name = it }
                    NameField(tr("Utarbeidet av", "Prepared by"), by, modifier = Modifier.weight(1f)) { by = it; st.by = it }
                }
                Action(tr("Lagre på enheten", "Save to device")) { saveText(file, report(log, s)) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Half(tr("Del rapport", "Share report")) { share(file, "text/plain", report(log, s)) }
                    Half(tr("Brudd til Excel", "Outages to Excel")) { saveCsv(T.fileName(tr("brudd", "outages"), log.name, now, "csv"), csv(s)) }
                }
                Column(Modifier.weight(1f)) { if (old.isNotEmpty()) Note(tr("Ferdige logger og sammenligning ligger lenger ned.", "Finished logs and comparison are further down.")) }
                if (!l.demo) EndLog(m)
            } }
        }
        if (running && s != null && board == null) {
            val v = s.verdict(log.obstructedPct)
            card(null, full = true) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GradeIcon(v, 40)
                    Column(Modifier.focusRequester(top).focusable()) {
                        Text("${log.name}: ${v.label.mid()}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(testing, color = LocalTokens.current.series, fontWeight = FontWeight.SemiBold)
                        Note(period)
                    }
                }
                if (!l.demo) LinearProgressIndicator({ (now - log.start).toFloat() / (hours * 3_600_000L) }, Modifier.fillMaxWidth())
                if (now - log.start > 15 * 60_000 && s.coveragePct < 80) Note(tr("Bare ${T.num(s.coveragePct, "%")} av perioden er målt. Resultatet er usikkert til dekningen er høyere.", "Only ${T.num(s.coveragePct, "%")} of the period has been measured. The result is uncertain until coverage is higher."))
                if (s.checks > 0) Note(T.checks(s.checks))
            }
            card(tr("Fartstest", "Speed test")) { SpeedBody(l, m, log.start) }
            if (!l.demo) card(tr("Valg for loggen", "Log options"), body = options)
            card(tr("Rapport", "Report")) {
                if (!l.demo) NameField(tr("Navn på logg og rapport", "Name of log and report"), name, m.defaultName(l)) { name = it; st.name = it }
                NameField(tr("Utarbeidet av (valgfritt)", "Prepared by (optional)"), by) { by = it; st.by = it }
                val file = T.fileName(kind, log.name, now, "txt")
                Action(tr("Lagre på enheten", "Save to device")) { saveText(file, report(log, s)) }
                Action(tr("Del rapport", "Share report"), primary = false) { share(file, "text/plain", report(log, s)) }
                Action(tr("Lagre bruddlogg til Excel", "Save outage log for Excel"), primary = false) { saveCsv(T.fileName(tr("brudd", "outages"), log.name, now, "csv"), csv(s)) }
                Note(tr("Du kan hente rapporten når som helst mens loggen går.", "You can get the report at any time while the log is running."))
                if (!l.demo) EndLog(m)
            }
            card(tr("Målt mot grensene", "Measured against the limits")) {
                Fact(tr("Oppetid", "Uptime"), T.uptime(s.uptimePct), Limits.uptime(s.uptimePct))
                Fact("Ping", T.num(s.ping, "ms"), Limits.ping(s.ping))
                Fact("Jitter", T.num(s.jitter, "ms"), Limits.jitter(s.jitter))
                Fact(tr("Pakketap", "Packet loss"), T.num(s.lossPct, "%", 1), Limits.loss(s.lossPct))
                log.obstructedPct?.let { Fact(tr("Sikt hindret", "View obstructed"), T.num(it, "%", 1), Limits.obstruction(it)) }
                Note(tr("Det svakeste punktet avgjør. Bra er 99,5 % oppetid, ping under 60 ms, jitter under 30 ms, og høyst 1 % tap og hindring.", "The weakest point decides. Good means 99.5% uptime, ping below 60 ms, jitter below 30 ms, and at most 1% loss and obstruction."))
            }
            card(tr("Holder linja til?", "Is the line good enough?")) {
                s.fits().forEach { Fact(it.name, it.grade.label.lowercase(), it.grade) }
                Note(tr("Videomøte og film krever minst én fartstest i perioden.", "Video calls and streaming need at least one speed test in the period."))
            }
            card(tr("Brudd og fart", "Outages and speed")) {
                Fact(tr("Brudd på linja", "Line outages"), if (s.outages.isEmpty()) tr("ingen", "none") else "${s.outages.size}, ${T.duration(s.downtimeMs)}")
                s.outages.maxByOrNull { it.durationMs }?.let { Fact(tr("Lengste", "Longest"), "${T.duration(it.durationMs)}, ${it.cause.title.mid()}") }
                Fact(tr("Hjemme, ikke regnet med", "At home, not counted"), "${s.homeOutages.size}")
                Fact(tr("Fart ned, median", "Download, median"), T.num(s.medianDown, "Mbit/s")); Fact(tr("Fart opp, median", "Upload, median"), T.num(s.medianUp, "Mbit/s"))
            }
            s.weatherNotes(log.kind).takeIf { it.isNotEmpty() }?.let { w -> card(tr("Været i perioden", "Weather in the period")) { w.forEach { Note(it) } } }
        }

        val all = (if (running && s != null) listOf(log to s) else emptyList()) + d?.old.orEmpty()
        if (all.size > 1) card(tr("Sammenlign to linjer", "Compare two lines"), full = true) {
            // Uten valg vises de to nyeste, eldste til venstre.
            val pair = (all.filter { it.first.start in picked }.takeIf { it.size == 2 } ?: all.take(2)).sortedBy { it.first.start }
            if (all.size > 2) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                all.forEach { (g, _) ->
                    FilterChip(pair.any { it.first.start == g.start }, { picked = (pair.map { it.first.start }.filter { it != pair.first().first.start } + g.start).distinct() }, { Text(g.name) }, enabled = pair.none { it.first.start == g.start })
                }
            }
            val (a, b) = pair
            Row(Modifier.fillMaxWidth()) { listOf("", a.first.name, b.first.name).forEach { Text(it, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 2) } }
            T.lines(a.second, a.first.obstructedPct).zip(T.lines(b.second, b.first.obstructedPct)).forEach { (x, y) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(x.name, Modifier.weight(1f), color = LocalTokens.current.ink2, style = MaterialTheme.typography.bodyMedium)
                    listOf(x, y).forEach { p ->
                        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            p.grade?.let { GradeIcon(it, 16) }
                            Text(p.value, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            val file = T.fileName(kind, "${a.first.name}-${b.first.name}", now, "txt")
            fun text() = demo + T.compare(a, b, by)
            Action(tr("Lagre sammenligningen", "Save comparison")) { saveText(file, text()) }
            Action(tr("Del sammenligningen", "Share comparison"), primary = false) { share(file, "text/plain", text()) }
        }

        d?.old.orEmpty().forEach { (g, x) ->
            card(tr("Ferdig logg: ${g.name}", "Finished log: ${g.name}")) {
                Note("${g.kind.label}, ${short.at(g.start)} ${tr("til", "to")} ${short.at(g.end)}")
                T.lines(x, g.obstructedPct).take(4).forEach { Fact(it.name, it.value, it.grade) }
                x.weatherNotes(g.kind).forEach { Note(it) }
                val file = T.fileName(kind, g.name, g.end, "txt")
                var ask by remember(g.start) { mutableStateOf(false) }
                FlowRow {
                    TextButton({ saveText(file, report(g, x)) }) { Text(tr("Lagre", "Save")) }
                    TextButton({ share(file, "text/plain", report(g, x)) }) { Text(tr("Del", "Share")) }
                    TextButton({ saveCsv(T.fileName(tr("brudd", "outages"), g.name, g.end, "csv"), csv(x)) }) { Text("Excel") }
                    if (!l.demo) TextButton({ ask = true }) { Text(tr("Slett", "Delete")) }
                }
                if (ask) Confirm(tr("Slette loggen?", "Delete the log?"), tr("Loggen forsvinner fra lista. Selve målingene beholdes.", "The log disappears from the list. The measurements themselves are kept."), tr("Slett", "Delete"), { ask = false }) { m.deleteLog(g) }
            }
        }

        if (!running && d != null) card(tr("Rapport for siste døgn", "Report for the last 24 hours")) {
            val g = LineLog(name.ifBlank { m.defaultName(l) }, d.day.from, d.day.to, l.dish?.obstructedPct, l.dish?.let { "${it.hardware} ${it.software}".trim() }.orEmpty(), m.kind(l))
            val file = T.fileName(kind, g.name, now, "txt")
            Note(if (d.day.enough) tr("Bruker det som alt er målt, uten å starte en logg. Målt: ${T.duration(d.day.coveredMs)}.", "Uses what has already been measured, without starting a log. Measured: ${T.duration(d.day.coveredMs)}.") else tr("Kommer når det er målt i minst ti minutter.", "Appears after at least ten minutes of measuring."))
            Action(tr("Lagre på enheten", "Save to device"), enabled = d.day.enough) { saveText(file, report(g, d.day)) }
            Action(tr("Del rapport", "Share report"), enabled = d.day.enough, primary = false) { share(file, "text/plain", report(g, d.day)) }
        }
        if (!running) card(tr("Slik får du en god logg", "How to get a good log")) {
            Note(tr("1. Logg linja du har i dag først, så har du noe å sammenligne med.", "1. Log the line you have today first, so you have something to compare with."))
            Note(tr("2. Sett opp Starlink i Starlink-appen, og bruk Monteringshjelp under Antenne til retningen er god.", "2. Set up Starlink in the Starlink app, and use Mounting aid under Dish until the direction is good."))
            Note(tr("3. La et nettbrett stå på lader nær ruteren, og start loggen der.", "3. Leave a tablet charging near the router, and start the log there."))
            Note(tr("4. Vent minst tolv timer før du vurderer sikten. Kartet bygges mens satellittene passerer.", "4. Wait at least twelve hours before judging the view. The map builds up as satellites pass."))
        }
    }
}

@Composable
private fun NameField(label: String, value: String, hint: String = "", modifier: Modifier = Modifier.fillMaxWidth(), change: (String) -> Unit) =
    OutlinedTextField(value, { change(it.take(60)) }, modifier, label = { Text(label, maxLines = 1) }, placeholder = if (hint.isEmpty()) null else ({ Text(hint) }), singleLine = true)

@Composable
private fun RowScope.Half(text: String, click: () -> Unit) =
    OutlinedButton(click, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(text, maxLines = 1) }

@Composable
private fun EndLog(m: Monitor) {
    var ask by remember { mutableStateOf(false) }
    Action(tr("Avslutt loggen", "End the log"), primary = false) { ask = true }
    if (ask) Confirm(tr("Avslutte loggen?", "End the log?"), tr("Loggen legges under Ferdige logger. Der kan du fortsatt hente rapporten.", "The log moves to Finished logs. You can still get the report there."), tr("Avslutt", "End"), { ask = false }) { m.stopLog() }
}

// ---------- Innstillinger ----------

/** Hva loggen måler, med beskjed når det ikke stemmer med det appen ser på nettet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineChoice(line: LineKind, l: Live, small: Boolean, set: (LineKind) -> Unit) {
    if (!small) Text(tr("Hva tester du?", "What are you testing?"), fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LineKind.entries.forEach { k -> FilterChip(line == k, { set(k) }, { Text(k.label) }) } }
    if (line != LineKind.STARLINK && l.dishFresh) Note(tr("Starlink-antennen svarer på dette nettet. Sjekk at enheten er på riktig Wi-Fi.", "The Starlink dish is answering on this network. Check that the device is on the right Wi-Fi."))
    if (line == LineKind.STARLINK && l.dishMissing) Note(tr("Ingen Starlink-antenne svarer på dette nettet. Sjekk at enheten er på riktig Wi-Fi.", "No Starlink dish is answering on this network. Check that the device is on the right Wi-Fi."))
}

/** Varighet og faste fartstester. Varigheter som loggen alt har passert med [elapsed], kan ikke velges. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogChoices(hours: Int, elapsed: Long, auto: Boolean, small: Boolean, setHours: (Int) -> Unit, setAuto: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(24 to tr("1 døgn", "1 day"), 72 to tr("3 døgn", "3 days"), 168 to tr("7 døgn", "7 days")).forEach { (h, n) ->
            FilterChip(hours == h, { setHours(h) }, { Text(n) }, enabled = elapsed < h * 3_600_000L)
        }
    }
    Toggle(tr("Fartstest natt, dag og kveld", "Speed test night, day and evening"), if (small) tr("Tre i døgnet. Mye data på rask fiber.", "Three a day. Heavy data use on fast fibre.") else tr("Tre tester i døgnet. Regn med 0,6 til 1,5 GB per døgn på Starlink, og mer på rask fiber.", "Three tests a day. Expect 0.6 to 1.5 GB per day on Starlink, and more on fast fibre."), auto, setAuto)
}

@Composable
private fun DomeNote(sky: ObstructionMap, dish: DishStatus) = Note(
    tr("Dra for å snu. Blått er fri sikt, rødt er hindret, og strålen viser dit antennen peker.", "Drag to turn. Blue is clear, red is obstructed, and the beam shows where the dish points.") +
        if (sky.northUp && dish.alignment()?.good == false) tr(" Den stiplede ringen viser dit den bør peke.", " The dashed ring shows where it should point.") else "",
)

@Composable
private fun Toggle(title: String, text: String, on: Boolean, change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, fontWeight = FontWeight.Medium); Note(text) }
    Switch(on, change)
}

@Composable
private fun Confirm(title: String, text: String, yes: String, close: () -> Unit, run: () -> Unit) = AlertDialog(
    close, { TextButton({ close(); run() }) { Text(yes) } }, dismissButton = { TextButton(close) { Text(tr("Avbryt", "Cancel")) } }, title = { Text(title) }, text = { Text(text) },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(l: Live, m: Monitor, pad: PaddingValues, setLook: (Look) -> Unit, setEnglish: (Boolean) -> Unit) {
    var look by remember { mutableStateOf(m.settings.look) }
    val st = m.settings
    var always by remember { mutableStateOf(st.alwaysOn) }
    var any by remember { mutableStateOf(st.anyNetwork) }
    var auto by remember { mutableStateOf(st.autoSpeed) }
    var checks by remember { mutableStateOf(st.checks) }
    var ask by remember { mutableStateOf(false) }
    val setAlways = rememberAlwaysOn(m) { always = it }
    val setWeather = rememberWeather(m)
    Cards(pad) {
        // Tittelen står på begge språk, så den kan finnes av en som har havnet på feil språk.
        card("Språk / Language") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!Lang.english, { setEnglish(false) }, { Text("NO  Norsk") })
                FilterChip(Lang.english, { setEnglish(true) }, { Text("EN  English") })
            }
        }
        card(tr("Måling", "Measuring")) {
            if (!BACKGROUND) Toggle(tr("Hold skjermen på", "Keep the screen on"), tr("Målingen går fast bare mens appen er framme. Med skjermen på og enheten på lader kan den gå hele døgnet.", "Measuring runs continuously only while the app is on screen. With the screen on and the device charging, it can run around the clock."), always, setAlways)
            else Toggle(tr("Mål hele døgnet", "Measure 24/7"), tr("Går videre når appen er lukket og etter omstart. Bruker strøm, så ha enheten på lader.", "Continues when the app is closed and after a restart. Uses power, so keep the device on its charger."), always, setAlways)
            if (!BACKGROUND) Toggle(tr("Stikkprøver i bakgrunnen", "Background checks"), tr("Når appen er lukket, måler den et halvt minutt av gangen og henter antennens bruddlogg. iOS bestemmer hvor ofte, og Bakgrunnsoppdatering må være på.", "While the app is closed, it measures for half a minute at a time and reads the dish's outage log. iOS decides how often, and Background App Refresh must be on."), checks) { checks = it; st.checks = it }
            Toggle(tr("Fartstest natt, dag og kveld", "Speed test night, day and evening"), tr("Regn med 0,6 til 1,5 GB per døgn.", "Expect 0.6 to 1.5 GB per day."), auto) { auto = it; st.autoSpeed = it }
            Toggle(tr("Mål også uten Starlink", "Measure without Starlink too"), tr("For å sammenligne med linja du har i dag. Slå av igjen når antennen er på plass.", "To compare with the line you have today. Turn it off again once the dish is in place."), any) { any = it; st.anyNetwork = it }
            Toggle(tr("Vær på Nå og i loggen", "Weather on Now and in the log"), l.weatherError?.takeIf { st.place == null } ?: tr("Omtrentlig posisjon hentes én gang når du slår på, og slettes når du slår av. Fiberlogger får ikke vær.", "Your approximate location is read once when you turn this on, and deleted when you turn it off. Fibre logs do not include weather."), l.weatherBusy || st.place != null, setWeather)
        }
        card(tr("Utseende", "Appearance")) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Look.entries.forEach { FilterChip(look == it, { look = it; setLook(it) }, { Text(it.title) }) } }
        }
        card("Demo") { Toggle(tr("Vis demotall", "Show demo data"), tr("Oppdiktede målinger i en egen database. De ekte tallene dine røres ikke.", "Made-up measurements in a separate database. Your real figures are not touched."), l.demo) { m.setDemo(it) } }
        card(tr("Personvern", "Privacy")) {
            Note(tr("Målingene blir på enheten. Appen har ingen konto, ingen sporing og ingen egen server. Den kobler seg bare til antennen, ruteren, 1.1.1.1 og 8.8.8.8, til Cloudflare når farten testes${if (BACKGROUND) ", og til GitHub for å se etter ny versjon" else ""}. Slår du på været, sendes posisjonen din, avrundet til omtrent én kilometer, til Meteorologisk institutt. Serienummer og posisjon leses ikke fra antennen.", "Measurements stay on this device. The app has no account, no tracking and no server of its own. It connects only to the dish, the router, 1.1.1.1 and 8.8.8.8, to Cloudflare for speed tests${if (BACKGROUND) ", and to GitHub to check for new versions" else ""}. If you turn on weather, your location, rounded to about one kilometre, is sent to MET Norway. The serial number and position are not read from the dish."))
            Action(tr("Slett alle målinger", "Delete all measurements"), primary = false) { ask = true }
            if (ask) Confirm(tr("Slette alle målinger?", "Delete all measurements?"), tr("Brudd, statistikk, fartstester og ferdige logger på denne enheten blir borte for godt.", "Outages, statistics, speed tests and finished logs on this device will be gone for good."), tr("Slett", "Delete"), { ask = false }) { m.clearAll() }
        }
    }
}
