package no.oversight.starlink

import android.content.Context
import android.content.SharedPreferences
import android.net.Network
import androidx.core.content.edit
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
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.DemoDish
import no.oversight.starlink.core.DishClient
import no.oversight.starlink.core.DishSource
import no.oversight.starlink.core.DishStatus
import no.oversight.starlink.core.Engine
import no.oversight.starlink.core.EngineSink
import no.oversight.starlink.core.Grade
import no.oversight.starlink.core.Lang
import no.oversight.starlink.core.Limits
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.LineLog
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.ObstructionMap
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Sample
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.Summary
import no.oversight.starlink.core.Text
import no.oversight.starlink.core.Weather
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import no.oversight.starlink.core.Words
import no.oversight.starlink.core.en
import no.oversight.starlink.core.mid
import no.oversight.starlink.core.tr

class Settings(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var demo: Boolean by bool("demo", false)
    var alwaysOn: Boolean by bool("always_on", false)
    /** Mål også når antennen ikke er funnet, for eksempel på fiber før bytte. */
    var anyNetwork: Boolean by bool("any_network", false)
    var autoSpeed: Boolean by bool("auto_speed", false)
    var look: Look
        get() = Look.entries.firstOrNull { it.name == prefs.getString("look", null) } ?: Look.NIGHT
        set(v) = prefs.edit { putString("look", v.name) }
    /** Følger språket på enheten til brukeren velger selv. */
    var english: Boolean
        get() = when (prefs.getString("lang", null)) { "en" -> true; "no" -> false; else -> Locale.getDefault().language !in setOf("nb", "nn", "no") }
        set(v) { prefs.edit { putString("lang", if (v) "en" else "no") }; Lang.english = v }
    /** Navnet på loggen som går, eller den neste. */
    var name: String
        get() = prefs.getString("name", "").orEmpty()
        set(v) = prefs.edit { putString("name", v) }
    var by: String
        get() = prefs.getString("by", "").orEmpty()
        set(v) = prefs.edit { putString("by", v) }

    /** Ferdige logger, nyeste først. */
    var logs: List<LineLog>
        get() = runCatching {
            val a = JSONArray(prefs.getString("logs", "[]"))
            List(a.length()) { i ->
                a.getJSONObject(i).run { LineLog(getString("name"), getLong("start"), getLong("end"), if (has("obstructed")) getDouble("obstructed").toFloat() else null, optString("dish")).let { l -> LineKind.entries.firstOrNull { it.name == optString("line") }?.let { l.copy(kind = it) } ?: l } }
            }
        }.getOrDefault(emptyList())
        set(v) = prefs.edit {
            putString("logs", JSONArray(v.map { JSONObject().put("name", it.name).put("start", it.start).put("end", it.end).put("dish", it.dish).put("line", it.kind.name).apply { it.obstructedPct?.let { o -> put("obstructed", o.toDouble()) } } }).toString())
        }
    /** Linja brukeren sier at loggen måler. Null til det er valgt. */
    var line: LineKind?
        get() = prefs.getString("line", null).let { n -> LineKind.entries.firstOrNull { it.name == n } }
        set(v) = prefs.edit { putString("line", v?.name) }
    /** Om været skal være med. Null til brukeren har svart. */
    var weather: Boolean?
        get() = if (prefs.contains("weather")) prefs.getBoolean("weather", false) else null
        set(v) = prefs.edit { if (v == null) remove("weather") else putBoolean("weather", v) }
    /** Omtrentlig posisjon for værvarselet, «bredde,lengde» med to desimaler. */
    var place: String?
        get() = prefs.getString("place", null)
        set(v) = prefs.edit { putString("place", v); remove("weather_next"); remove("weather_modified") }
    var testStart: Long
        get() = prefs.getLong("test_start", 0)
        set(v) = prefs.edit { putLong("test_start", v) }
    var testHours: Int
        get() = prefs.getInt("test_hours", 72)
        set(v) = prefs.edit { putInt("test_hours", v) }

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = prefs.edit { putBoolean(key, value) }
    }
}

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
class Monitor(private val app: Context, val settings: Settings, private val watcher: LanWatcher, private val alerts: Alerts) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val single = Dispatchers.IO.limitedParallelism(1) // motoren og databasen tåler bare én om gangen
    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

    private var realDb = Db(app, "oversight.db")
    private var demoDb = Db(app, "demo.db")
    val db: Db get() = if (settings.demo) demoDb else realDb

    private val forecasting = Mutex()
    private var visible = false
    private var service = false
    private var job: Job? = null
    @Volatile private var speedBusy = false

    fun setVisible(v: Boolean) { visible = v; refresh() }
    fun setService(v: Boolean) { service = v; _live.update { it.copy(service = v) }; refresh() }

    @Synchronized
    private fun refresh() {
        val want = visible || service
        if (want && job?.isActive != true) job = scope.launch { run() }
        if (!want) { job?.cancel(); job = null }
    }

    @Synchronized
    private fun restart() {
        val old = job
        job = null
        old?.cancel()
        if (visible || service) job = scope.launch { old?.join(); run() }
    }

    fun setEnglish(on: Boolean) { settings.english = on; alerts.channels(); _live.update { it.copy(speedError = null, weatherError = null) } }

    fun setDemo(on: Boolean) {
        scope.launch {
            job?.let { it.cancel(); it.join() }
            withContext(single) {
                settings.demo = on
                if (on) DemoDish.seed(System.currentTimeMillis()).let {
                    demoDb.seed(it.minutes, it.outages, it.speeds, it.weather)
                    for (i in 0L..6L) demoDb.addUsage(LocalDate.now().minusDays(i), (9 + i * 5 % 7) * 1_000_000_000L, (1 + i % 2) * 700_000_000L)
                }
            }
            _live.value = Live(demo = on, service = service, rev = _live.value.rev + 1)
            restart()
        }
    }

    suspend fun <T> read(f: (Db) -> T): T = withContext(Dispatchers.IO) { f(db) }

    fun clearAll() { scope.launch(single) { db.clear(); if (!settings.demo) { settings.logs = emptyList(); settings.place = settings.place }; changed() } }

    // ---------- logg ----------

    /** Loggen som går, slik den er akkurat nå. */
    fun current(l: Live = _live.value, now: Long = System.currentTimeMillis()): LineLog =
        LineLog(settings.name.ifBlank { defaultName(l) }, settings.testStart, minOf(now, settings.testStart + settings.testHours * 3_600_000L), l.dish?.obstructedPct, l.dish?.let { "${it.hardware} ${it.software}".trim() }.orEmpty(), kind(l))

    /** Linja som logges: det brukeren har valgt, ellers et forslag. */
    fun kind(l: Live = _live.value) = settings.line ?: LineKind.guess(settings.name, l.dishKnown)

    /** Linja enheten faktisk måler nå. Svarer antennen, er det Starlink, uansett hva loggen er satt til. */
    fun measured(l: Live = _live.value) = if (l.dishFresh) LineKind.STARLINK else kind(l)

    fun defaultName(l: Live) = if (l.dishKnown) "Starlink" else tr("Dagens linje", "Current line")

    @Synchronized
    fun startLog() {
        if (settings.testStart != 0L) return
        if (settings.name.isBlank()) settings.name = defaultName(_live.value)
        settings.line = kind()
        settings.testStart = System.currentTimeMillis()
        changed()
        speedTest()
    }

    /** Legger loggen i lista over ferdige, med sikten slik den er nå. */
    @Synchronized
    fun stopLog() {
        if (settings.testStart == 0L) return
        settings.logs = listOf(current()) + settings.logs
        settings.testStart = 0
        settings.name = ""
        settings.line = null
        changed()
    }

    @Synchronized
    fun deleteLog(log: LineLog) { settings.logs = settings.logs - log; changed() }

    private fun changed() = _live.update { it.copy(rev = it.rev + 1) }

    private suspend fun run() {
        val demo = settings.demo
        val store = db
        val fake = DemoDish()
        val engine = Engine(object : EngineSink {
            override fun onMinute(m: Minute) {
                store.add(m)
                val s = settings
                if (!demo && s.testStart > 0 && System.currentTimeMillis() >= s.testStart + s.testHours * 3_600_000L) stopLog()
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
        withContext(single) { store.prune(System.currentTimeMillis()) }
        try {
            kotlinx.coroutines.coroutineScope {
                launch { probeLoop(engine, demo, fake) }
                launch { dishLoop(engine, store, demo, fake) }
                if (!demo) launch { speedLoop(store) }
                if (!demo) launch { while (true) { forecast(); delay(60_000) } }
            }
        } finally {
            withContext(NonCancellable + single) { engine.stop() }
            _live.update { it.copy(mode = Mode.STOPPED, outageSince = null, outageCause = null) }
        }
    }

    private suspend fun probeLoop(engine: Engine, demo: Boolean, fake: DemoDish) = kotlinx.coroutines.coroutineScope {
        var net: Network? = null
        var turn = 0
        while (isActive) {
            val began = System.nanoTime()
            val now = System.currentTimeMillis()
            val found = if (demo) null else watcher.lan.value
            val lan = found?.takeIf { withContext(Dispatchers.IO) { Probe.allowed(it.net) } }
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
                val gw = async(Dispatchers.IO) { lan.gateway?.let { Probe.gateway(lan.net, it) } }
                val first = Probe.targets[turn % 2]
                val a = withContext(Dispatchers.IO) { Probe.connect(lan.net, first, 443) }
                val b = if (a == null) withContext(Dispatchers.IO) { Probe.connect(lan.net, Probe.targets[(turn + 1) % 2], 443) } else null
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
            delay((STEP - (System.nanoTime() - began) / 1_000_000).coerceAtLeast(200))
        }
    }

    private suspend fun dishLoop(engine: Engine, store: Db, demo: Boolean, fake: DemoDish) = kotlinx.coroutines.coroutineScope {
        var net: Network? = null
        var client: DishClient? = null
        var lastHistory = 0L
        var fails = 0
        var before: DishStatus? = null
        try {
            while (isActive) {
                val lan = watcher.lan.value
                if (!demo && lan?.net != net) {
                    client?.close()
                    net = lan?.net
                    client = lan?.let { DishClient(it.net.socketFactory) }
                    lastHistory = 0
                    fails = 0
                }
                val src: DishSource? = if (demo) fake else client
                val now = System.currentTimeMillis()
                val s = src?.let { withContext(Dispatchers.IO) { try { it.status() } catch (_: IOException) { null } } }
                if (src != null) withContext(single) { engine.onDish(System.currentTimeMillis(), s) }
                if (s != null) {
                    fails = 0
                    if (!demo) withContext(single) { compare(before, s, store) }
                    before = s
                    _live.update { it.copy(dish = s, dishKnown = true, dishFresh = true, dishMissing = false, mode = if (it.mode == Mode.NOT_STARLINK) Mode.OK else it.mode) }
                    if (now - lastHistory > HISTORY) {
                        lastHistory = now
                        history(src, store, demo)
                    }
                } else {
                    fails++
                    if (fails >= 2 && src != null) _live.update { it.copy(dishFresh = false, dishMissing = !it.dishKnown) }
                }
                val fast = visible || engine.outageSince != null
                delay(if (fast) 2_000 else 10_000)
            }
        } finally {
            client?.close()
        }
    }

    private suspend fun history(src: DishSource, store: Db, demo: Boolean) {
        val (h, m) = withContext(Dispatchers.IO) {
            val h = try { src.history() } catch (_: IOException) { null }
            val m = try { src.map() } catch (_: IOException) { null }
            h to m
        }
        _live.update { it.copy(map = m ?: it.map, watts = h?.avgWatts ?: it.watts) }
        if (h == null || demo) return
        withContext(single) {
            store.mergeDish(h.outages)
            val since = settings.prefs.getLong("counter", -1)
            if (since >= 0) h.bytesSince(since).let { (d, u) -> store.addUsage(LocalDate.now(), d, u) }
            settings.prefs.edit { putLong("counter", h.counter) }
        }
        changed()
    }

    /** Logger endringer på antennen, og varsler om dem som betyr noe. */
    private fun compare(a: DishStatus?, b: DishStatus, store: Db) {
        fun log(title: Words, text: Words, notify: Boolean) {
            store.add(Event(System.currentTimeMillis(), title, text))
            if (notify) alerts.event(title.text, text.text)
            changed()
        }
        val p = settings.prefs
        val sw = p.getString("sw", null)
        if (b.software.isNotEmpty() && b.software != sw) {
            if (sw != null) log("Ny programvare i antennen" en "New dish software", "Fra $sw til ${b.software}. Følg med på ping og fart de neste dagene." en "From $sw to ${b.software}. Keep an eye on ping and speed over the next few days.", false)
            p.edit { putString("sw", b.software) }
        }
        val boots = p.getInt("boots", -1)
        if (b.bootCount != null && b.bootCount != boots) {
            if (boots >= 0) log("Antennen startet på nytt" en "Dish restarted", "Årsak: ${b.bootReason?.no ?: "ikke oppgitt av antennen"}." en "Cause: ${b.bootReason?.en ?: "not given by the dish"}.", true)
            p.edit { putInt("boots", b.bootCount!!) }
        }
        for (n in b.alerts - a?.alerts.orEmpty().toSet()) log(n.names, n.help, n.serious)
        if (a != null) for (n in a.alerts - b.alerts.toSet()) log("Over: ${n.names.no.mid()}" en "Cleared: ${n.names.en.mid()}", "Antennen melder ikke lenger dette." en "The dish no longer reports this.", false)
        b.blocked?.takeIf { it != a?.blocked }?.let { log("Starlink har sperret linja" en "Starlink has blocked the line", "Årsak: ${it.no}. Se abonnementet i Starlink-appen." en "Cause: ${it.en}. Check the subscription in the Starlink app.", true) }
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
            val place = if (allowed) Place.find(app) else null
            settings.weather = if (place == null) null else true
            if (place != null) settings.place = place
            val error = when {
                place != null -> null
                allowed -> tr("Fant ikke posisjonen. Slå på Posisjon i Android og prøv igjen.", "Could not find your location. Turn on Location in Android and try again.")
                else -> tr("Appen fikk ikke lov til å bruke posisjonen. Du kan tillate det i Android, under appens tillatelser.", "The app was not allowed to use your location. You can allow it in Android, under the app's permissions.")
            }
            _live.update { it.copy(weatherBusy = false, weatherError = error, rev = it.rev + 1) }
            if (place != null) forecast()
        }
    }

    /** Henter varselet når det forrige er gått ut. Går på nettet enheten bruker, også mobilnettet, og er ikke en del av målingen. */
    private suspend fun forecast() = forecasting.withLock {
        val place = settings.place ?: return@withLock
        val p = settings.prefs
        val now = System.currentTimeMillis()
        // Er klokka stilt tilbake, skal ikke et gammelt tidspunkt stoppe varselet.
        if (now < p.getLong("weather_next", 0).takeIf { it < now + 3 * Weather.HOUR }.let { it ?: 0 }) return@withLock
        try {
            val r = withContext(Dispatchers.IO) { Met.get(place, p.getString("weather_modified", null)) }
            withContext(single) {
                if (settings.place != place) return@withContext // slått av eller flyttet imens
                r.hours.filter { it.t >= Weather.hour(now) }.forEach(realDb::add)
                p.edit { putLong("weather_next", minOf(maxOf(r.expires, now + 30 * 60_000L) + (0..300_000L).random(), now + 2 * Weather.HOUR)); putString("weather_modified", r.modified) }
            }
            _live.update { it.copy(weatherError = null, rev = it.rev + 1) }
        } catch (_: IOException) {
            p.edit { putLong("weather_next", now + 10 * 60_000L) }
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
                withContext(single) { store.add(Speed(System.currentTimeMillis(), 214f, 24f, 32f)) }
            } else {
                val lan = watcher.lan.value ?: throw IOException(tr("enheten er ikke på hjemmenettet", "this device is not on the home network"))
                val r = withContext(Dispatchers.IO) {
                    SpeedTest(lan.net).run(System.currentTimeMillis(), _live.value.net) { n, v -> _live.update { it.copy(speedPhase = n, speedNow = v) } }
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
            val now = System.currentTimeMillis()
            // En logg skal ha minst én fartstest, også når den ved start ble avbrutt.
            val log = settings.testStart
            val slot = if (settings.autoSpeed) slotKey() else null
            val want = when {
                log > 0 && store.speeds(log, Long.MAX_VALUE).isEmpty() -> "log-$log"
                slot != null && settings.prefs.getString("speed_slot", "") != slot -> slot
                else -> continue
            }
            if (want != goal) { goal = want; tries = 0; next = 0 }
            if (now < next || tries >= WAIT.size) continue
            // Fartstjeneren kan svare at det er for mange forespørsler, så det ventes lenger for hvert forsøk.
            next = now + WAIT[tries++] * 60_000L
            if (speed(store) && slot != null) settings.prefs.edit { putString("speed_slot", slot) }
        }
    }

    /** Døgnets faste tester, for eksempel «2026-12-30-20». Null utenom tidsrommene. */
    private fun slotKey(): String? {
        val now = LocalDateTime.now()
        return SLOTS.lastOrNull { now.hour >= it && now.hour < it + 3 }?.let { "${now.toLocalDate()}-$it" }
    }

    private companion object {
        const val STEP = 3_000L
        const val HISTORY = 5 * 60_000L
        const val LIVE_POINTS = 200
        val SLOTS = listOf(3, 12, 20)
        val WAIT = listOf(3, 10, 30, 60) // minutter etter hvert forsøk
    }
}
