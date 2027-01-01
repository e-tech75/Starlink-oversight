package no.oversight.starlink

import no.oversight.starlink.core.WEAK_IN_WEATHER
import no.oversight.starlink.core.DishAlert
import no.oversight.starlink.core.nowMs
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.Day
import no.oversight.starlink.core.DishOutage
import no.oversight.starlink.core.DishReason
import no.oversight.starlink.core.Engine
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.Words
import kotlin.math.abs

data class Event(val t: Long, val title: Words, val text: Words)

/** Uten varsler som bare er gjentatt. Et varsel tas med på nytt når det har vært borte i mellomtiden. Nyeste først, både inn og ut. */
fun List<Event>.withoutRepeats(): List<Event> {
    val on = HashSet<String>()
    return asReversed().filter { e ->
        val t = e.title.no
        val alert = DishAlert.entries.firstOrNull { t == it.names.no || t == it.over.no } ?: DishAlert.LOW_SIGNAL.takeIf { t == WEAK_IN_WEATHER.no }
        if (alert == null) true
        else if (t == alert.over.no) { on -= alert.names.no; if (alert == DishAlert.LOW_SIGNAL) on -= WEAK_IN_WEATHER.no; true }
        else on.add(t)
    }.asReversed()
}

/** Om varselet sto på ved tidspunktet [at]. Listen har nyeste først. */
fun List<Event>.waiting(a: DishAlert, at: Long) =
    firstOrNull { it.t <= at && (it.title.no == a.names.no || it.title.no == a.over.no) }?.let { it.title.no == a.names.no && at - it.t < 14L * 86_400_000 } == true
data class Usage(val day: Day, val down: Long, val up: Long)

/** Én rad i et svar. Kolonnene telles fra null. */
interface Row {
    fun long(i: Int): Long
    fun text(i: Int): String
    fun float(i: Int): Float?
}

/** Versjonen av databasen. 2 la til været, 3 stikkprøvene. Målingene fra før røres ikke. */
const val DB_VERSION = 3
private const val WEATHER = "CREATE TABLE weather(t INTEGER PRIMARY KEY, temp REAL, rain REAL, wind REAL, symbol TEXT)"
private const val PROBE = "CREATE TABLE probe(t INTEGER PRIMARY KEY)"

/** Det som må kjøres for å komme fra versjon [old], der 0 er en ny database. */
fun upgrade(old: Int): List<String> = if (old == 0) SCHEMA else listOfNotNull(WEATHER.takeIf { old < 2 }, PROBE.takeIf { old < 3 })

private val SCHEMA = listOf(
    "CREATE TABLE minute(t INTEGER PRIMARY KEY, covered INTEGER, sent INTEGER, lost INTEGER, ping REAL, pmax REAL, jitter REAL, gw REAL, down REAL, up REAL)",
    "CREATE TABLE outage(id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, stop INTEGER, cause TEXT, detail TEXT, dish INTEGER)",
    "CREATE INDEX outage_start ON outage(start)",
    "CREATE TABLE event(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, title TEXT, body TEXT)",
    "CREATE TABLE speed(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, down REAL, up REAL, ping REAL)",
    "CREATE TABLE usage(day TEXT PRIMARY KEY, down INTEGER, up INTEGER)",
    WEATHER,
    PROBE,
)

/** Alle målingene. Demo bruker en egen fil, så oppdiktede tall aldri havner sammen med ekte. */
class Db(private val sql: Sql) {
    fun add(m: Minute) {
        // Stopper og starter målingen i samme minutt, slås de to delene sammen.
        val old = minutes(m.t, m.t).firstOrNull()
        fun mix(a: Float?, b: Float?) = if (a == null) b else if (b == null) a else (a + b) / 2
        val n = if (old == null) m else Minute(
            m.t, old.coveredMs + m.coveredMs, old.sent + m.sent, old.lost + m.lost, mix(old.ping, m.ping),
            listOfNotNull(old.pingMax, m.pingMax).maxOrNull(), mix(old.jitter, m.jitter), mix(old.gw, m.gw), mix(old.down, m.down), mix(old.up, m.up),
        )
        sql.exec("INSERT OR REPLACE INTO minute VALUES(?,?,?,?,?,?,?,?,?,?)", n.t, n.coveredMs, n.sent, n.lost, n.ping, n.pingMax, n.jitter, n.gw, n.down, n.up)
    }

    fun minutes(from: Long, to: Long) = sql.query("SELECT t,covered,sent,lost,ping,pmax,jitter,gw,down,up FROM minute WHERE t>=? AND t<=? ORDER BY t", from, to) {
        Minute(it.long(0), it.long(1), it.long(2).toInt(), it.long(3).toInt(), it.float(4), it.float(5), it.float(6), it.float(7), it.float(8), it.float(9))
    }

    fun add(o: Outage) = sql.exec("INSERT INTO outage(start,stop,cause,detail,dish) VALUES(?,?,?,?,?)", o.start, o.end, o.cause.name, o.detail, if (o.fromDish) 1 else 0)

    fun outages(from: Long, to: Long) = sql.query("SELECT id,start,stop,cause,detail,dish FROM outage WHERE stop>=? AND start<=? ORDER BY start DESC", from, to) { c ->
        Outage(c.long(1), c.long(2), Cause.entries.firstOrNull { it.name == c.text(3) } ?: Cause.UNKNOWN, c.text(4), c.long(5) == 1L, c.long(0))
    }

    /** Legger inn antennens egen bruddlogg, og forklarer brudd appen alt har sett. */
    fun mergeDish(list: List<DishOutage>) {
        if (list.isEmpty()) return
        sql.tx {
            val known = outages(list.minOf { it.startMs } - 60_000, Long.MAX_VALUE)
            for (o in known) if (!o.updated) Engine.refine(o, list)?.let { sql.exec("UPDATE outage SET cause=?, detail=? WHERE id=?", it.cause.name, it.detail, o.id) }
            for (d in list) {
                val same = known.firstOrNull { it.fromDish && abs(it.start - d.startMs) <= 1500 }
                if (same == null) add(Outage(d.startMs, d.endMs, d.reason.cause, d.reason.key, fromDish = true))
                else if (d.endMs > same.end) sql.exec("UPDATE outage SET stop=? WHERE id=?", d.endMs, same.id)
            }
        }
    }

    /** Merker bruddene rundt en omstart som skyldtes ny programvare. [boot] er da antennen startet. */
    fun markUpdate(boot: Long) = outages(boot - 3 * 60_000, boot + 3 * 60_000).filter { it.cause == Cause.DISH && !it.updated }
        .forEach { sql.exec("UPDATE outage SET detail=? WHERE id=?", DishReason.UPDATED.key, it.id) }

    fun add(e: Event) = sql.exec("INSERT INTO event(t,title,body) VALUES(?,?,?)", e.t, e.title.pack(), e.text.pack())
    fun events(limit: Int) = sql.query("SELECT t,title,body FROM event ORDER BY t DESC LIMIT $limit") { Event(it.long(0), Words.unpack(it.text(1)), Words.unpack(it.text(2))) }

    fun add(s: Speed) = sql.exec("INSERT INTO speed(t,down,up,ping) VALUES(?,?,?,?)", s.t, s.down, s.up, s.ping)
    fun speeds(from: Long, to: Long) = sql.query("SELECT t,down,up,ping FROM speed WHERE t>=? AND t<=? ORDER BY t DESC", from, to) { Speed(it.long(0), it.float(1) ?: 0f, it.float(2) ?: 0f, it.float(3)) }

    /** En stikkprøve gjort mens appen var lukket. Selve målingen ligger sammen med de andre minuttene. */
    fun addCheck(t: Long) = sql.exec("INSERT OR IGNORE INTO probe VALUES(?)", t)
    fun checks(from: Long, to: Long) = sql.query("SELECT COUNT(*) FROM probe WHERE t>=? AND t<=?", from, to) { it.long(0).toInt() }.first()

    /** Et nyere varsel erstatter det gamle for samme time. */
    fun add(w: Weather) = sql.exec("INSERT OR REPLACE INTO weather VALUES(?,?,?,?,?)", w.t, w.temp, w.rain, w.wind, w.symbol)

    /** Timene som rører ved tidsrommet, også den som alt var i gang. */
    fun weatherNow() = nowMs().let { weather(it, it) }.firstOrNull()
    fun weather(from: Long, to: Long) = sql.query("SELECT t,temp,rain,wind,symbol FROM weather WHERE t>? AND t<=? ORDER BY t", from - Weather.HOUR, to) { Weather(it.long(0), it.float(1), it.float(2), it.float(3), it.text(4)) }

    fun addUsage(day: Day, down: Long, up: Long) {
        sql.exec("INSERT OR IGNORE INTO usage VALUES(?,0,0)", day.toString())
        sql.exec("UPDATE usage SET down=down+?, up=up+? WHERE day=?", down, up, day.toString())
    }

    fun usage(days: Int) = sql.query("SELECT day,down,up FROM usage ORDER BY day DESC LIMIT $days") { Usage(Day.parse(it.text(0)), it.long(1), it.long(2)) }

    fun seed(minutes: List<Minute>, outages: List<Outage>, speeds: List<Speed>, weather: List<Weather> = emptyList()) = sql.tx {
        listOf("minute", "outage", "event", "speed", "usage", "weather", "probe").forEach { sql.exec("DELETE FROM $it") }
        minutes.forEach(::add); outages.forEach(::add); speeds.forEach(::add); weather.forEach(::add)
    }

    fun clear() = seed(emptyList(), emptyList(), emptyList())

    /** Minuttene, været og stikkprøvene spares i et halvt år. Brudd og fartstester spares for godt. */
    fun prune(now: Long) = listOf("minute", "weather", "probe").forEach { sql.exec("DELETE FROM $it WHERE t<?", now - 183L * 86_400_000) }
}
