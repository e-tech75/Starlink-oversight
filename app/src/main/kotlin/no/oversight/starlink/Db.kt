package no.oversight.starlink

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.DishOutage
import no.oversight.starlink.core.Engine
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Speed
import no.oversight.starlink.core.Weather
import java.time.LocalDate
import no.oversight.starlink.core.Words

data class Event(val t: Long, val title: Words, val text: Words)
data class Usage(val day: LocalDate, val down: Long, val up: Long)

/** Alle målingene. Demo bruker en egen fil, så oppdiktede tall aldri havner sammen med ekte. */
class Db(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 2) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE minute(t INTEGER PRIMARY KEY, covered INTEGER, sent INTEGER, lost INTEGER, ping REAL, pmax REAL, jitter REAL, gw REAL, down REAL, up REAL)")
        db.execSQL("CREATE TABLE outage(id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, stop INTEGER, cause TEXT, detail TEXT, dish INTEGER)")
        db.execSQL("CREATE INDEX outage_start ON outage(start)")
        db.execSQL("CREATE TABLE event(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, title TEXT, body TEXT)")
        db.execSQL("CREATE TABLE speed(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, down REAL, up REAL, ping REAL)")
        db.execSQL("CREATE TABLE usage(day TEXT PRIMARY KEY, down INTEGER, up INTEGER)")
        weather(db)
    }

    /** Versjon 2 la til været. Målingene fra før røres ikke. */
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { if (old < 2) weather(db) }

    private fun weather(db: SQLiteDatabase) = db.execSQL("CREATE TABLE weather(t INTEGER PRIMARY KEY, temp REAL, rain REAL, wind REAL, symbol TEXT)")

    private fun Cursor.f(i: Int) = if (isNull(i)) null else getFloat(i)
    private fun <T> q(sql: String, vararg a: Any, row: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, a.map { it.toString() }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(row(c)) } }

    fun add(m: Minute) {
        // Stopper og starter målingen i samme minutt, slås de to delene sammen.
        val old = q("SELECT * FROM minute WHERE t=?", m.t, row = ::minute).firstOrNull()
        fun mix(a: Float?, b: Float?) = if (a == null) b else if (b == null) a else (a + b) / 2
        val n = if (old == null) m else Minute(
            m.t, old.coveredMs + m.coveredMs, old.sent + m.sent, old.lost + m.lost, mix(old.ping, m.ping),
            listOfNotNull(old.pingMax, m.pingMax).maxOrNull(), mix(old.jitter, m.jitter), mix(old.gw, m.gw), mix(old.down, m.down), mix(old.up, m.up),
        )
        writableDatabase.insertWithOnConflict("minute", null, ContentValues().apply {
            put("t", n.t); put("covered", n.coveredMs); put("sent", n.sent); put("lost", n.lost); put("ping", n.ping); put("pmax", n.pingMax)
            put("jitter", n.jitter); put("gw", n.gw); put("down", n.down); put("up", n.up)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun minute(c: Cursor) =
        Minute(c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.f(4), c.f(5), c.f(6), c.f(7), c.f(8), c.f(9))

    fun minutes(from: Long, to: Long) = q("SELECT * FROM minute WHERE t>=? AND t<=? ORDER BY t", from, to, row = ::minute)

    fun add(o: Outage) {
        writableDatabase.insert("outage", null, ContentValues().apply {
            put("start", o.start); put("stop", o.end); put("cause", o.cause.name); put("detail", o.detail); put("dish", if (o.fromDish) 1 else 0)
        })
    }

    fun outages(from: Long, to: Long) = q("SELECT id,start,stop,cause,detail,dish FROM outage WHERE stop>=? AND start<=? ORDER BY start DESC", from, to) { c ->
        Outage(c.getLong(1), c.getLong(2), Cause.entries.firstOrNull { it.name == c.getString(3) } ?: Cause.UNKNOWN, c.getString(4), c.getInt(5) == 1, c.getLong(0))
    }

    /** Legger inn antennens egen bruddlogg, og forklarer brudd appen alt har sett. */
    fun mergeDish(list: List<DishOutage>) {
        if (list.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val known = outages(list.minOf { it.startMs } - 60_000, Long.MAX_VALUE)
            for (o in known) Engine.refine(o, list)?.let {
                db.update("outage", ContentValues().apply { put("cause", it.cause.name); put("detail", it.detail) }, "id=?", arrayOf(o.id.toString()))
            }
            for (d in list) {
                val same = known.firstOrNull { it.fromDish && kotlin.math.abs(it.start - d.startMs) <= 1500 }
                if (same == null) add(Outage(d.startMs, d.endMs, d.reason.cause, d.reason.key, fromDish = true))
                else if (d.endMs > same.end) db.update("outage", ContentValues().apply { put("stop", d.endMs) }, "id=?", arrayOf(same.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun add(e: Event) { writableDatabase.insert("event", null, ContentValues().apply { put("t", e.t); put("title", e.title.pack()); put("body", e.text.pack()) }) }
    fun events(limit: Int) = q("SELECT t,title,body FROM event ORDER BY t DESC LIMIT $limit") { Event(it.getLong(0), Words.unpack(it.getString(1)), Words.unpack(it.getString(2))) }

    fun add(s: Speed) { writableDatabase.insert("speed", null, ContentValues().apply { put("t", s.t); put("down", s.down); put("up", s.up); put("ping", s.ping) }) }
    fun speeds(from: Long, to: Long) = q("SELECT t,down,up,ping FROM speed WHERE t>=? AND t<=? ORDER BY t DESC", from, to) { Speed(it.getLong(0), it.getFloat(1), it.getFloat(2), it.f(3)) }

    /** Et nyere varsel erstatter det gamle for samme time. */
    fun add(w: Weather) {
        writableDatabase.insertWithOnConflict("weather", null, ContentValues().apply {
            put("t", w.t); put("temp", w.temp); put("rain", w.rain); put("wind", w.wind); put("symbol", w.symbol)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Timene som rører ved tidsrommet, også den som alt var i gang. */
    fun weather(from: Long, to: Long) = q("SELECT t,temp,rain,wind,symbol FROM weather WHERE t>? AND t<=? ORDER BY t", from - Weather.HOUR, to) { Weather(it.getLong(0), it.f(1), it.f(2), it.f(3), it.getString(4)) }

    fun addUsage(day: LocalDate, down: Long, up: Long) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO usage VALUES(?,0,0)", arrayOf(day.toString()))
        writableDatabase.execSQL("UPDATE usage SET down=down+?, up=up+? WHERE day=?", arrayOf(down, up, day.toString()))
    }

    fun usage(days: Int) = q("SELECT day,down,up FROM usage ORDER BY day DESC LIMIT $days") { Usage(LocalDate.parse(it.getString(0)), it.getLong(1), it.getLong(2)) }

    fun seed(minutes: List<Minute>, outages: List<Outage>, speeds: List<Speed>, weather: List<Weather> = emptyList()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("minute", "outage", "event", "speed", "usage", "weather").forEach { db.delete(it, null, null) }
            minutes.forEach(::add); outages.forEach(::add); speeds.forEach(::add); weather.forEach(::add)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() = seed(emptyList(), emptyList(), emptyList())

    /** Minuttene og været spares i et halvt år. Brudd og fartstester spares for godt. */
    fun prune(now: Long) { writableDatabase.delete("minute", "t<?", arrayOf((now - 183L * 86_400_000).toString())); writableDatabase.delete("weather", "t<?", arrayOf((now - 183L * 86_400_000).toString())) }
}
