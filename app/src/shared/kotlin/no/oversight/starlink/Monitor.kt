package no.oversight.starlink

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import no.oversight.starlink.core.DishAlert
import no.oversight.starlink.core.DishParser
import no.oversight.starlink.core.explain
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.Day
import no.oversight.starlink.core.DemoDish
import no.oversight.starlink.core.DishSource
import no.oversight.starlink.core.DishStatus
import no.oversight.starlink.core.Engine
import no.oversight.starlink.core.EngineSink
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Lang
import no.oversight.starlink.core.IOException
import no.oversight.starlink.core.Limits
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.LineLog
import no.oversight.starlink.core.Lock
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.ObstructionMap
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Sample
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.Summary
import no.oversight.starlink.core.Text
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.Words
import no.oversight.starlink.core.en
import no.oversight.starlink.core.mid
import no.oversight.starlink.core.nanos
import no.oversight.starlink.core.nowMs
import no.oversight.starlink.core.tr
import kotlin.math.abs

class Settings(val prefs: Prefs) {
    var demo: Boolean by bool("demo", false)
    var alwaysOn: Boolean by bool("always_on", false)
    /** Mål også når antennen ikke er funnet, for eksempel på fiber før bytte. */
    var anyNetwork: Boolean by bool("any_network", false)
    var autoSpeed: Boolean by bool("auto_speed", false)
    var look: Look
        get() = Look.entries.firstOrNull { it.name == prefs.string("look") } ?: Look.NIGHT
        set(v) = prefs.put("look", v.name)
    /** Følger språket på enheten til brukeren velger selv. */
    var english: Boolean
        get() = when (prefs.string("lang")) { "en" -> true; "no" -> false; else -> deviceLanguage() !in setOf("nb", "nn", "no") }
        set(v) { prefs.put("lang", if (v) "en" else "no"); Lang.english = v }
    /** Navnet på loggen som går, eller den neste. */
    var name: String
        get() = prefs.string("name").orEmpty()
        set(v) = prefs.put("name", v)
    var by: String
        get() = prefs.string("by").orEmpty()
        set(v) = prefs.put("by", v)

    /** Ferdige logger, nyeste først. */
    var logs: List<LineLog>
        get() = runCatching { logsFromJson(prefs.string("logs") ?: "[]") }.getOrDefault(emptyList())
        set(v) = prefs.put("logs", logsToJson(v))
    /** Linja brukeren sier at loggen måler. Null til det er valgt. */
    var line: LineKind?
        get() = prefs.string("line").let { n -> LineKind.entries.firstOrNull { it.name == n } }
        set(v) = if (v == null) prefs.remove("line") else prefs.put("line", v.name)
    /** Om været skal være med. Null til brukeren har svart. */
    var weather: Boolean?
        get() = if (prefs.has("weather")) prefs.bool("weather", false) else null
        set(v) = if (v == null) prefs.remove("weather") else prefs.put("weather", v)
    /** Stikkprøver mens appen er lukket. Brukes bare på iOS. */
    var checks by bool("checks", true)
    /** Omtrentlig posisjon for værvarselet, «bredde,lengde» med to desimaler. */
    var place: String?
        get() = prefs.string("place")
        set(v) { if (v == null) prefs.remove("place") else prefs.put("place", v); prefs.remove("weather_next"); prefs.remove("weather_modified") }
    var testStart: Long
        get() = prefs.long("test_start", 0)
        set(v) = prefs.put("test_start", v)
    var testHours: Int
        get() = prefs.int("test_hours", 72)
        set(v) = prefs.put("test_hours", v)

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.bool(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = prefs.put(key, value)
    }
}

fun kindOf(name: String?) = LineKind.entries.firstOrNull { it.name == name }

/** Hjemmenettet. Alle målinger bindes hit, ellers ville telefonen brukt mobilnettet når Starlink er nede. */
data class Lan(val net: Net, val gateway: String?, val wifi: Boolean, val rssi: Int?, val linkMbps: Int?)

enum class Mode { STOPPED, NO_LAN, NOT_STARLINK, OK, DOWN }

data class Live(
    val mode: Mode = Mode.STOPPED,
    val demo: Boolean = false,
    /** Tjenesten går, så målingen fortsetter når appen lukkes. */
    val service: Boolean = false,
    val lan: Lan? = null,
    /** Enheten er på Wi-Fi, men Android lar ikke appen bruke det direkte. Som regel er det en VPN. */
    val blocked: Boolean = false,
    val pings: List<Pair<Long, Float?>> = emptyList(),
    val gwMs: Float? = null,
    val gwKnown: Boolean = false,
    val dish: DishStatus? = null,
    /** Antennen har svart på dette nettet, også om den er stille akkurat nå. */
    val dishKnown: Boolean = false,
    val dishFresh: Boolean = false,
    /** Antennen er spurt nok ganger til å si at den ikke er på dette nettet. */
    val dishMissing: Boolean = false,
    val map: ObstructionMap? = null,
    val watts: Float? = null,
    val outageSince: Long? = null,
    val outageCause: Cause? = null,
    val speedPhase: String? = null,
    val speedNow: Float = 0f,
    val speedError: String? = null,
    val weatherBusy: Boolean = false,
    val weatherError: String? = null,
    /** Øker når noe nytt er lagret, så skjermene leser på nytt. */
    val rev: Int = 0,
) {
    val net get() = pings.lastOrNull()?.second

    /** De siste to minuttene. */
    private val recent get() = pings.takeLast(40).mapNotNull { it.second }
    val ping get() = Summary.median(recent)
    val jitter get() = Engine.jitter(recent)

    fun grade() = when (mode) {
        Mode.DOWN -> Grade.BAD
        Mode.OK -> if (recent.size < 5) Grade.NONE else maxOf(Limits.ping(ping), Limits.jitter(jitter))
        else -> Grade.NONE
    }
}

/** Kjører målingene. Går så lenge appen er synlig eller tjenesten er på. */
@OptIn(ExperimentalCoroutinesApi::class)
class Monitor(open: (String) -> Sql, val settings: Settings, private val watcher: LanWatcher, private val alerts: Alerts, private val locate: suspend () -> String?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val single = io.limitedParallelism(1) // motoren og databasen tåler bare én om gangen
    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

    private var realDb = Db(open("oversight.db"))
    private var demoDb = Db(open("demo.db"))
    val db: Db get() = if (settings.demo) demoDb else realDb

    private val lock = Lock()
    private val forecasting = Mutex()
    private var visible = false
    private var service = false
    private var checking = false
    private var job: Job? = null
    @Volatile private var speedBusy = false

    fun setVisible(v: Boolean) { visible = v; refresh() }
    fun setService(v: Boolean) { service = v; _live.update { it.copy(service = v) }; refresh() }

    private fun refresh() = lock.use {
        val want = visible || service || checking
        if (want && job?.isActive != true) job = scope.launch { run() }
        if (!want) { job?.cancel(); job = null }
    }

    /** Måler en kort stund mens appen er lukket. Kommer den fram imens, går målingen videre som vanlig. */
    suspend fun check(ms: Long = 22_000) {
        if (visible || service || settings.demo) return
        val began = nowMs()
        checking = true
        refresh()
        try { delay(ms) } finally {
            withContext(NonCancellable) {
                checking = false
                val old = lock.use { job }
                refresh()
                if (!visible) old?.join() // siste minutt må være lagret før iOS stopper appen
                withContext(single) { if (realDb.minutes(began / 60_000 * 60_000, nowMs()).isNotEmpty()) realDb.addCheck(began) }
                changed()
            }
        }
    }

    init {
        // Demo kan være på uten at databasen er fylt, for eksempel når appen ble lukket mens den ble laget.
        if (settings.demo) scope.launch(single) { if (demoDb.speeds(0, Long.MAX_VALUE).isEmpty()) { fillDemo(); changed() } }
    }

    private fun restart() = lock.use {
        val old = job
        job = null
        old?.cancel()
        if (visible || service || checking) job = scope.launch { old?.join(); run() }
    }

    fun setEnglish(on: Boolean) { settings.english = on; alerts.channels(); _live.update { it.copy(speedError = null, weatherError = null) } }

    private fun fillDemo() = DemoDish.seed(nowMs()).let {
        demoDb.seed(it.minutes, it.outages, it.speeds, it.weather)
        for (i in 0..6) demoDb.addUsage(Day.of(nowMs()) - i, (9 + i * 5 % 7) * 1_000_000_000L, (1 + i % 2) * 700_000_000L)
    }

    fun setDemo(on: Boolean) {
        scope.launch {
            job?.let { it.cancel(); it.join() }
            withContext(single) {
                settings.demo = on
                if (on) fillDemo()
            }
            _live.value = Live(demo = on, service = service, rev = _live.value.rev + 1)
            restart()
        }
    }

    suspend fun <T> read(f: (Db) -> T): T = withContext(io) { f(db) }

    fun clearAll() { scope.launch(single) { db.clear(); if (!settings.demo) { settings.logs = emptyList(); settings.place = settings.place }; changed() } }

    // ---------- logg ----------

    /** Loggen som går, slik den er akkurat nå. */
    fun current(l: Live = _live.value, now: Long = nowMs()): LineLog =
        LineLog(settings.name.ifBlank { defaultName(l) }, settings.testStart, minOf(now, settings.testStart + settings.testHours * 3_600_000L), l.dish?.obstructedPct, l.dish?.let { "${it.hardware} ${it.software}".trim() }.orEmpty(), kind(l))

    /** Linja som logges: det brukeren har valgt, ellers et forslag. */
    fun kind(l: Live = _live.value) = settings.line ?: LineKind.guess(settings.name, l.dishKnown)

    /** Linja enheten faktisk måler nå. Svarer antennen, er det Starlink, uansett hva loggen er satt til. */
    fun measured(l: Live = _live.value) = if (l.dishFresh) LineKind.STARLINK else kind(l)

    fun defaultName(l: Live) = if (l.dishKnown) "Starlink" else tr("Dagens linje", "Current line")

    fun startLog() = lock.use {
        if (settings.testStart != 0L) return@use
        if (settings.name.isBlank()) settings.name = defaultName(_live.value)
        settings.line = kind()
        settings.testStart = nowMs()
        changed()
        speedTest()
    }

    /** Legger loggen i lista over ferdige, med sikten slik den er nå. */
    fun stopLog() = lock.use {
        if (settings.testStart == 0L) return@use
        settings.logs = listOf(current()) + settings.logs
        settings.testStart = 0
        settings.name = ""
        settings.line = null
        changed()
    }

    fun deleteLog(log: LineLog) = lock.use { settings.logs = settings.logs - log; changed() }

    private fun changed() = _live.update { it.copy(rev = it.rev + 1) }

    private suspend fun run() {
        val demo = settings.demo
        val store = db
        val fake = DemoDish()
        val engine = Engine(object : EngineSink {
            override fun onMinute(m: Minute) {
                store.add(m)
                val s = settings
                if (!demo && s.testStart > 0 && nowMs() >= s.testStart + s.testHours * 3_600_000L) stopLog()
                changed()
            }
            override fun onOutageStart(start: Long, cause: Cause) { if (!demo) alerts.outageStart(start, cause) }
            override fun onOutageEnd(o: Outage) {
                store.add(o)
                if (!demo) alerts.outageEnd(o)
                changed()
            }
        })
        _live.update { Live(demo = demo, service = service, rev = it.rev) }
        withContext(single) { store.prune(nowMs()) }
        try {
            kotlinx.coroutines.coroutineScope {
                launch { probeLoop(engine, demo, fake) }
                launch { dishLoop(engine, store, demo, fake) }
                if (!demo) launch { speedLoop(store) }
                if (!demo) launch { while (true) { forecast(); delay(60_000) } }
            }
        } finally {
            // Når jobben er avbrutt, kjøres ingenting etter et bytte av tråd. Derfor står alt inni.
            withContext(NonCancellable + single) {
                engine.stop()
                _live.update { it.copy(mode = Mode.STOPPED, outageSince = null, outageCause = null) }
            }
        }
    }

    private suspend fun probeLoop(engine: Engine, demo: Boolean, fake: DemoDish) = kotlinx.coroutines.coroutineScope {
        var net: Net? = null
        var turn = 0
        while (isActive) {
            val began = nanos()
            val now = nowMs()
            val found = if (demo) null else watcher.lan.value
            val lan = found?.takeIf { withContext(io) { Probe.allowed(it.net) } }
            _live.update { it.copy(blocked = found != null && lan == null) }
            if (!demo && lan?.net != net) {
                net = lan?.net
                _live.update { it.copy(gwKnown = false, dishKnown = false, dishFresh = false, dishMissing = false, dish = null, gwMs = null) }
            }
            val sample: Sample
            if (demo) {
                val ms = if (fake.down(now)) null else fake.status().pingMs
                sample = Sample(now, true, ms, 3f + turn % 3, true)
                _live.update { it.copy(gwKnown = true, gwMs = sample.gwMs) }
            } else if (lan == null) {
                sample = Sample(now, false, null)
                _live.update { it.copy(mode = Mode.NO_LAN, lan = null) }
            } else {
                val gw = async(io) { lan.gateway?.let { Probe.gateway(lan.net, it) } }
                val first = Probe.targets[turn % 2]
                val a = withContext(io) { Probe.connect(lan.net, first, 443) }
                val b = if (a == null) withContext(io) { Probe.connect(lan.net, Probe.targets[(turn + 1) % 2], 443) } else null
                val g = gw.await()
                val known = _live.value.gwKnown || g != null
                _live.update { it.copy(lan = watcher.lan.value ?: lan, gwMs = g, gwKnown = known) }
                val on = settings.anyNetwork || _live.value.dishKnown
                sample = Sample(now, on, a ?: b, g, known, sent = if (a == null) 2 else 1, lost = if (a != null) 0 else if (b != null) 1 else 2)
            }
            turn++
            withContext(single) { engine.tick(sample) }
            _live.update {
                it.copy(
                    mode = when {
                        !sample.onLine -> if (lan == null) Mode.NO_LAN else Mode.NOT_STARLINK
                        engine.outageSince != null -> Mode.DOWN
                        else -> Mode.OK
                    },
                    outageSince = engine.outageSince, outageCause = engine.currentCause,
                    pings = if (lan == null && !demo) it.pings else (it.pings + (now to sample.netMs)).takeLast(LIVE_POINTS),
                )
            }
            delay((STEP - (nanos() - began) / 1_000_000).coerceAtLeast(200))
        }
    }

    private suspend fun dishLoop(engine: Engine, store: Db, demo: Boolean, fake: DemoDish) = kotlinx.coroutines.coroutineScope {
        var net: Net? = null
        var client: DishSource? = null
        var lastHistory = 0L
        var fails = 0
        try {
            while (isActive) {
                val lan = watcher.lan.value
                if (!demo && lan?.net != net) {
                    client?.close()
                    net = lan?.net
                    client = lan?.let { dishSource(it.net) }
                    lastHistory = 0
                    fails = 0
                }
                val src: DishSource? = if (demo) fake else client
                val now = nowMs()
                val s = src?.let { withContext(io) { try { it.status() } catch (_: IOException) { null } } }
                if (src != null) withContext(single) { engine.onDish(nowMs(), s) }
                if (s != null) {
                    fails = 0
                    if (!demo) withContext(single) { compare(s, store) }
                    _live.update { it.copy(dish = s, dishKnown = true, dishFresh = true, dishMissing = false, mode = if (it.mode == Mode.NOT_STARLINK) Mode.OK else it.mode) }
                    if (now - lastHistory > HISTORY) {
                        lastHistory = now
                        history(src, store, demo)
                    }
                } else {
                    fails++
                    if (fails >= 2 && src != null) _live.update { it.copy(dishFresh = false, dishMissing = !it.dishKnown) }
                }
                val fast = visible || checking || engine.outageSince != null
                delay(if (fast) 2_000 else 10_000)
            }
        } finally {
            client?.close()
        }
    }

    private suspend fun history(src: DishSource, store: Db, demo: Boolean) {
        val (h, m) = withContext(io) {
            val h = try { src.history() } catch (_: IOException) { null }
            val m = try { src.map() } catch (_: IOException) { null }
            h to m
        }
        _live.update { it.copy(map = m ?: it.map, watts = h?.avgWatts ?: it.watts) }
        if (h == null || demo) return
        withContext(single) {
            store.mergeDish(h.outages)
            settings.prefs.long("updated", 0).takeIf { it > 0 }?.let(store::markUpdate)
            val since = settings.prefs.long("counter", -1)
            if (since >= 0) h.bytesSince(since).let { (d, u) -> store.addUsage(Day.of(nowMs()), d, u) }
            settings.prefs.put("counter", h.counter)
        }
        changed()
    }

    /** Logger endringer på antennen, og varsler om dem som betyr noe. */
    private fun compare(b: DishStatus, store: Db) {
        fun log(title: Words, text: Words, notify: Boolean) {
            store.add(Event(nowMs(), title, text))
            if (notify) alerts.event(title.text, text.text)
            changed()
        }
        val p = settings.prefs
        val sw = p.string("sw")
        val booted = b.uptimeS?.let { nowMs() - it * 1000 }
        // Antennen oppgir ikke alltid årsaken. Ventet en oppdatering da den startet, og gjør den ikke det lenger, var det den.
        fun near(key: String) = booted != null && abs(booted - p.long(key, 0)) <= 30_000
        if (booted != null && !near("boot_seen") && DishAlert.INSTALL_PENDING !in b.alerts) {
            val once = sw != null && b.software.isNotEmpty() && b.software != sw && b.bootCount == p.int("boots", -1) + 1
            if (b.bootReason == DishParser.UPDATE || b.bootReason == null && (once || store.events(200).waiting(DishAlert.INSTALL_PENDING, booted))) p.put("updated", booted)
            p.put("boot_seen", booted)
        }
        val update = near("updated")
        if (b.software.isNotEmpty() && b.software != sw) {
            if (sw != null) log("Ny programvare i antennen" en "New dish software", "Fra $sw til ${b.software}. Følg med på ping og fart de neste dagene." en "From $sw to ${b.software}. Keep an eye on ping and speed over the next few days.", false)
            p.put("sw", b.software)
        }
        val boots = p.int("boots", -1)
        if (b.bootCount != null && b.bootCount != boots) {
            if (boots >= 0) log("Antennen startet på nytt" en "Dish restarted", "Årsak: ${b.bootReason?.no ?: if (update) "trolig en programvareoppdatering" else "ikke oppgitt av antennen"}." en "Cause: ${b.bootReason?.en ?: if (update) "probably a software update" else "not given by the dish"}.", !update)
            p.put("boots", b.bootCount!!)
        }
        // Huskes til neste gang appen åpnes, ellers ble de samme varslene skrevet på nytt hver gang.
        val before = p.string("alerts").orEmpty().split(',').mapNotNull { k -> DishAlert.entries.firstOrNull { it.name == k } }
        for (n in b.alerts - before.toSet()) {
            val (title, text) = n.explain(store.weatherNow())
            log(title, text, n.serious && title == n.names) // været er det ingen vits i å varsle om
        }
        for (n in before - b.alerts.toSet()) log(n.over, "Antennen melder ikke lenger dette." en "The dish no longer reports this.", false)
        if (before.toSet() != b.alerts.toSet()) p.put("alerts", b.alerts.joinToString(",") { it.name })
        val block = b.blocked?.no.orEmpty()
        b.blocked?.takeIf { block != p.string("blocked") }?.let { log("Starlink har sperret linja" en "Starlink has blocked the line", "Årsak: ${it.no}. Se abonnementet i Starlink-appen." en "Cause: ${it.en}. Check the subscription in the Starlink app.", true) }
        if (block != p.string("blocked").orEmpty()) p.put("blocked", block)
    }

    // ---------- vær ----------

    /** Slår været av eller på. Posisjonen hentes én gang, og slettes når været slås av. */
    fun weather(on: Boolean, allowed: Boolean) {
        if (!on) {
            settings.weather = false
            settings.place = null
            _live.update { it.copy(weatherError = null, rev = it.rev + 1) }
            return
        }
        if (_live.value.weatherBusy) return
        _live.update { it.copy(weatherBusy = true, weatherError = null) }
        scope.launch {
            val place = if (allowed) locate() else null
            settings.weather = if (place == null) null else true
            if (place != null) settings.place = place
            val error = when {
                place != null -> null
                else -> placeHelp(allowed)
            }
            _live.update { it.copy(weatherBusy = false, weatherError = error, rev = it.rev + 1) }
            if (place != null) forecast()
        }
    }

    /** Henter varselet når det forrige er gått ut. Går på nettet enheten bruker, også mobilnettet, og er ikke en del av målingen. */
    private suspend fun forecast() = forecasting.withLock {
        val place = settings.place ?: return@withLock
        val p = settings.prefs
        val now = nowMs()
        // Er klokka stilt tilbake, skal ikke et gammelt tidspunkt stoppe varselet.
        if (now < p.long("weather_next", 0).takeIf { it < now + 7 * Weather.HOUR }.let { it ?: 0 }) return@withLock
        try {
            // Svaret sier hvor lenge det gjelder. Utenfor Norden er det flere timer.
            val r = withContext(io) { Met.get(place, p.string("weather_modified")) }
            withContext(single) {
                if (settings.place != place) return@withContext // slått av eller flyttet imens
                r.hours.filter { it.t >= Weather.hour(now) }.forEach(realDb::add)
                p.put("weather_next", minOf(maxOf(r.expires, now + 30 * 60_000L) + (0..300_000L).random(), now + 6 * Weather.HOUR))
                r.modified?.let { p.put("weather_modified", it) } ?: p.remove("weather_modified")
            }
            _live.update { it.copy(weatherError = null, rev = it.rev + 1) }
        } catch (_: IOException) {
            p.put("weather_next", now + 10 * 60_000L)
            _live.update { it.copy(weatherError = tr("Fikk ikke hentet varselet. Prøver igjen om litt.", "Could not get the forecast. Trying again shortly.")) }
        }
    }

    // ---------- fartstest ----------

    fun speedTest() { scope.launch { speed(db) } }

    /** Svarer om testen ble fullført. */
    private suspend fun speed(store: Db): Boolean {
        if (speedBusy) return false
        speedBusy = true
        _live.update { it.copy(speedPhase = tr("Starter", "Starting"), speedNow = 0f, speedError = null) }
        try {
            if (settings.demo) {
                repeat(8) { i ->
                    _live.update { it.copy(speedPhase = if (i < 4) tr("Laster ned", "Downloading") else tr("Laster opp", "Uploading"), speedNow = if (i < 4) 180f + 9 * i else 18f + i) }
                    delay(300)
                }
                withContext(single) { store.add(Speed(nowMs(), 214f, 24f, 32f)) }
            } else {
                val lan = watcher.lan.value ?: throw IOException(tr("enheten er ikke på hjemmenettet", "this device is not on the home network"))
                val r = withContext(io) {
                    SpeedTest(lan.net).run(nowMs(), _live.value.net) { n, v -> _live.update { it.copy(speedPhase = n, speedNow = v) } }
                }
                withContext(single) { store.add(r) }
            }
            changed()
            return true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _live.update { it.copy(speedError = tr("Testen ble ikke fullført", "The test did not finish") + ": ${e.message ?: tr("ukjent feil", "unknown error")}") }
            return false
        } finally {
            speedBusy = false
            _live.update { it.copy(speedPhase = null) }
        }
    }

    /** Faste tester natt, dag og kveld. Kjøres på Starlink, eller på linja brukeren har bedt om å måle. */
    private suspend fun speedLoop(store: Db) {
        var goal = ""
        var tries = 0
        var next = 0L
        while (true) {
            delay(60_000)
            if (_live.value.mode != Mode.OK || speedBusy) continue
            val now = nowMs()
            // En logg skal ha minst én fartstest, også når den ved start ble avbrutt.
            val log = settings.testStart
            val slot = if (settings.autoSpeed) slotKey() else null
            val want = when {
                log > 0 && store.speeds(log, Long.MAX_VALUE).isEmpty() -> "log-$log"
                slot != null && settings.prefs.string("speed_slot") != slot -> slot
                else -> continue
            }
            if (want != goal) { goal = want; tries = 0; next = 0 }
            if (now < next || tries >= WAIT.size) continue
            // Fartstjeneren kan svare at det er for mange forespørsler, så det ventes lenger for hvert forsøk.
            next = now + WAIT[tries++] * 60_000L
            if (speed(store) && slot != null) settings.prefs.put("speed_slot", slot)
        }
    }

    /** Døgnets faste tester, for eksempel «2026-12-30-20». Null utenom tidsrommene. */
    private fun slotKey(): String? {
        val now = nowMs()
        return SLOTS.lastOrNull { Day.hour(now) in it until it + 3 }?.let { "${Day.of(now)}-$it" }
    }

    private companion object {
        const val STEP = 3_000L
        const val HISTORY = 5 * 60_000L
        const val LIVE_POINTS = 200
        val SLOTS = listOf(3, 12, 20)
        val WAIT = listOf(3, 10, 30, 60) // minutter etter hvert forsøk
    }
}
