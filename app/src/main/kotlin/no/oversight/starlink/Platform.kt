package no.oversight.starlink

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Network
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import no.oversight.starlink.core.DishClient
import no.oversight.starlink.core.DishSource
import no.oversight.starlink.core.LineLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// Det de delte skjermene og målingen trenger fra Android. iOS har sin egen utgave, med de samme navnene.

typealias Net = Network

val io: CoroutineDispatcher = Dispatchers.IO

/** Målingen kan gå videre når appen er lukket. */
const val BACKGROUND = true

fun deviceLanguage(): String = Locale.getDefault().language
fun dishSource(net: Net): DishSource = DishClient(net.socketFactory)
fun Settings(c: Context) = Settings(Prefs(c))

class Prefs(c: Context) {
    private val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun has(key: String) = p.contains(key)
    fun remove(key: String) = p.edit { remove(key) }
    fun string(key: String): String? = p.getString(key, null)
    fun bool(key: String, def: Boolean) = p.getBoolean(key, def)
    fun int(key: String, def: Int) = p.getInt(key, def)
    fun long(key: String, def: Long) = p.getLong(key, def)
    fun put(key: String, v: String) = p.edit { putString(key, v) }
    fun put(key: String, v: Boolean) = p.edit { putBoolean(key, v) }
    fun put(key: String, v: Int) = p.edit { putInt(key, v) }
    fun put(key: String, v: Long) = p.edit { putLong(key, v) }
}

fun logsFromJson(s: String): List<LineLog> = JSONArray(s).let { a ->
    List(a.length()) { i ->
        a.getJSONObject(i).run { LineLog(getString("name"), getLong("start"), getLong("end"), if (has("obstructed")) getDouble("obstructed").toFloat() else null, optString("dish")).let { l -> kindOf(optString("line"))?.let { l.copy(kind = it) } ?: l } }
    }
}

fun logsToJson(v: List<LineLog>): String = JSONArray(
    v.map { JSONObject().put("name", it.name).put("start", it.start).put("end", it.end).put("dish", it.dish).put("line", it.kind.name).apply { it.obstructedPct?.let { o -> put("obstructed", o.toDouble()) } } },
).toString()

class Sql(context: Context, name: String) : SQLiteOpenHelper(context, name, null, DB_VERSION) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) = upgrade(0).forEach(db::execSQL)
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = upgrade(old).forEach(db::execSQL)

    fun exec(sql: String, vararg a: Any?) = writableDatabase.execSQL(sql, a)

    fun <T> query(sql: String, vararg a: Any, row: (Row) -> T): List<T> =
        readableDatabase.rawQuery(sql, a.map { it.toString() }.toTypedArray()).use { c ->
            val r = CursorRow(c)
            buildList { while (c.moveToNext()) add(row(r)) }
        }

    fun tx(f: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try { f(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    private class CursorRow(private val c: Cursor) : Row {
        override fun long(i: Int) = c.getLong(i)
        override fun text(i: Int): String = c.getString(i)
        override fun float(i: Int) = if (c.isNull(i)) null else c.getFloat(i)
    }
}
