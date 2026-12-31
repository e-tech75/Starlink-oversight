package no.oversight.starlink

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.NativeSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.DishSource
import no.oversight.starlink.core.H2Dish
import no.oversight.starlink.core.LineLog
import no.oversight.starlink.core.Lock
import no.oversight.starlink.core.Outage
import platform.Foundation.NSJSONSerialization
import platform.Foundation.NSLocale
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.preferredLanguages

// Det de delte skjermene og målingen trenger fra iOS. Android har sin egen utgave, med de samme navnene.

val io: CoroutineDispatcher = Dispatchers.IO

/** iOS stopper appen når den legges bort. Døgnmåling krever at skjermen er på og appen framme. */
const val BACKGROUND = false

fun deviceLanguage(): String = (NSLocale.preferredLanguages.firstOrNull() as? String)?.substringBefore('-') ?: "en"
fun dishSource(net: Net): DishSource = H2Dish { TcpPipe(net, "192.168.100.1", 9200) }

class Prefs(private val p: NSUserDefaults = NSUserDefaults.standardUserDefaults) {
    fun has(key: String) = p.objectForKey(key) != null
    fun remove(key: String) = p.removeObjectForKey(key)
    fun string(key: String): String? = p.stringForKey(key)
    fun bool(key: String, def: Boolean) = if (has(key)) p.boolForKey(key) else def
    fun int(key: String, def: Int) = if (has(key)) p.integerForKey(key).toInt() else def
    fun long(key: String, def: Long) = if (has(key)) p.integerForKey(key) else def
    fun put(key: String, v: String) = p.setObject(v, key)
    fun put(key: String, v: Boolean) = p.setBool(v, key)
    fun put(key: String, v: Int) = p.setInteger(v.toLong(), key)
    fun put(key: String, v: Long) = p.setInteger(v, key)
}

fun logsFromJson(s: String): List<LineLog> {
    val data = NSString.create(string = s).dataUsingEncoding(NSUTF8StringEncoding) ?: return emptyList()
    val all = NSJSONSerialization.JSONObjectWithData(data, 0u, null) as? List<*> ?: return emptyList()
    return all.mapNotNull { x ->
        val o = x as? Map<*, *> ?: return@mapNotNull null
        fun n(k: String) = o[k] as? Number
        LineLog(o["name"] as? String ?: return@mapNotNull null, n("start")?.toLong() ?: return@mapNotNull null, n("end")?.toLong() ?: return@mapNotNull null, n("obstructed")?.toFloat(), o["dish"] as? String ?: "").let { l -> kindOf(o["line"] as? String)?.let { l.copy(kind = it) } ?: l }
    }
}

fun logsToJson(v: List<LineLog>): String {
    val all = v.map { l -> buildMap<Any?, Any?> { put("name", l.name); put("start", l.start); put("end", l.end); put("dish", l.dish); put("line", l.kind.name); l.obstructedPct?.let { put("obstructed", it.toDouble()) } } }
    val data = NSJSONSerialization.dataWithJSONObject(all, 0u, null) ?: return "[]"
    return NSString.create(data, NSUTF8StringEncoding).toString()
}

/** Én forbindelse til databasen, brukt av én tråd om gangen. */
class Sql(path: String) {
    private val lock = Lock()
    private val db: SQLiteConnection = NativeSQLiteDriver().open(path)

    init {
        val old = query("PRAGMA user_version") { it.long(0) }.first().toInt()
        if (old < DB_VERSION) tx {
            upgrade(old).forEach { exec(it) }
            exec("PRAGMA user_version=$DB_VERSION")
        }
    }

    private fun bind(s: SQLiteStatement, a: Array<out Any?>) = a.forEachIndexed { i, v ->
        when (v) {
            null -> s.bindNull(i + 1)
            is Float -> s.bindDouble(i + 1, v.toDouble())
            is Number -> s.bindLong(i + 1, v.toLong())
            else -> s.bindText(i + 1, v.toString())
        }
    }

    fun exec(sql: String, vararg a: Any?): Unit = lock.use {
        val s = db.prepare(sql)
        try { bind(s, a); s.step() } finally { s.close() }
        Unit
    }

    fun <T> query(sql: String, vararg a: Any, row: (Row) -> T): List<T> = lock.use {
        val s = db.prepare(sql)
        try {
            bind(s, a)
            val r = object : Row {
                override fun long(i: Int) = s.getLong(i)
                override fun text(i: Int) = s.getText(i)
                override fun float(i: Int) = if (s.isNull(i)) null else s.getDouble(i).toFloat()
            }
            buildList { while (s.step()) add(row(r)) }
        } finally { s.close() }
    }

    fun tx(f: () -> Unit) = lock.use {
        db.execSQL("BEGIN IMMEDIATE")
        try { f(); db.execSQL("COMMIT") } catch (e: Throwable) { runCatching { db.execSQL("ROLLBACK") }; throw e }
    }

    fun close() = lock.use { db.close() }
}

/** På iOS måles det bare mens appen er framme, og da står alt på skjermen. Egne varsler trengs ikke. */
class Alerts {
    fun channels() = Unit
    fun outageStart(start: Long, cause: Cause) = Unit
    fun outageEnd(o: Outage) = Unit
    fun event(title: String, text: String) = Unit
}
