package no.oversight.starlink.core

import kotlin.math.abs

/**
 * Én måling. [onLine] er false når enheten ikke er på Starlink-nettet.
 * [gwMs] er null når ruteren ikke svarte, og [gwKnown] sier om den noen gang har svart på dette nettet.
 */
data class Sample(
    val t: Long,
    val onLine: Boolean,
    val netMs: Float?,
    val gwMs: Float? = null,
    val gwKnown: Boolean = false,
    val sent: Int = 1,
    val lost: Int = if (netMs == null) 1 else 0,
)

data class Outage(val start: Long, val end: Long, val cause: Cause, val detail: String = "", val fromDish: Boolean = false, val id: Long = 0) {
    val durationMs get() = end - start
    val updated get() = detail == DishReason.UPDATED.key
    val title get() = if (updated) tr("Programvareoppdatering", "Software update") else cause.title
    val advice get() = if (updated) tr("Antennen startet på nytt for å ta i bruk ny programvare. Det skjer som regel om natta, og du trenger ikke gjøre noe.", "The dish restarted to use new software. It usually happens at night, and you don't need to do anything.") else cause.advice
    fun overlaps(s: Long, e: Long, slackMs: Long = 6000) = start <= e + slackMs && s <= end + slackMs
}

/** Ett minutt med målinger. [coveredMs] er tiden det faktisk ble målt. */
data class Minute(
    val t: Long, val coveredMs: Long, val sent: Int, val lost: Int,
    val ping: Float?, val pingMax: Float?, val jitter: Float?, val gw: Float?,
    val down: Float?, val up: Float?,
)

interface EngineSink {
    fun onMinute(m: Minute)
    fun onOutageStart(start: Long, cause: Cause)
    fun onOutageEnd(o: Outage)
}

/** Avgjør når linja er nede, hvor feilen ligger, og samler målingene minutt for minutt. Kalles fra én tråd. */
class Engine(private val sink: EngineSink) {
    private var last: Long = 0
    private var failSince: Long = 0
    private var declared = false
    private var dishOkAt: Long = 0
    private var dishFailAt: Long = 0
    private var reason: DishReason? = null
    private var gwFailed = 0
    private var gwOk = 0
    private var wifiLostAt: Long = 0

    private var minute = 0L
    private var covered = 0L
    private var sent = 0
    private var lost = 0
    private val pings = ArrayList<Float>()
    private val gws = ArrayList<Float>()
    private val downs = ArrayList<Float>()
    private val ups = ArrayList<Float>()

    val outageSince: Long? get() = if (declared) failSince else null
    val currentCause: Cause? get() = if (declared) cause() else null

    fun onDish(t: Long, s: DishStatus?) {
        if (s == null) { dishFailAt = t; return }
        dishOkAt = t
        downs += s.downMbps
        ups += s.upMbps
        if (failSince > 0 && s.outage != null && (reason == null || reason == DishReason.UNKNOWN)) reason = s.outage
    }

    fun tick(s: Sample) {
        if (last > 0 && (s.t - last > GAP || s.t < last)) { // enheten sov eller klokka hoppet: vi vet ikke hva som skjedde
            closeOutage(last)
            wifiLostAt = 0
            flush()
            last = 0
        }
        if (!s.onLine) {
            closeOutage(last)
            if (wifiLostAt == 0L && last > 0) wifiLostAt = s.t
            flush()
            if (wifiLostAt > 0) last = s.t
            return
        }
        if (wifiLostAt > 0) {
            if (s.t - wifiLostAt >= DECLARE) sink.onOutageEnd(Outage(wifiLostAt, s.t, Cause.WIFI))
            wifiLostAt = 0
            last = 0
        }
        val m = s.t / 60_000 * 60_000
        if (m != minute) { flush(); minute = m }
        if (last > 0) covered += s.t - last
        last = s.t
        sent += s.sent
        lost += s.lost
        s.netMs?.let { pings += it }
        s.gwMs?.let { gws += it }

        if (s.netMs != null) {
            closeOutage(s.t)
            return
        }
        if (failSince == 0L) { failSince = s.t; reason = null; gwFailed = 0; gwOk = 0 }
        if (s.gwKnown) if (s.gwMs == null) gwFailed++ else gwOk++
        if (!declared && s.t - failSince >= DECLARE) {
            declared = true
            sink.onOutageStart(failSince, cause())
        }
    }

    /** Når målingen stoppes. */
    fun stop() {
        closeOutage(last)
        flush()
        last = 0
        wifiLostAt = 0
    }

    private fun cause(): Cause {
        val r = reason
        val dishAnswered = dishOkAt >= failSince
        return when {
            r != null && r != DishReason.UNKNOWN -> r.cause
            gwFailed > gwOk && !dishAnswered -> Cause.ROUTER
            dishAnswered -> Cause.BEYOND
            dishFailAt >= failSince -> Cause.DISH
            else -> Cause.UNKNOWN
        }
    }

    private fun closeOutage(end: Long) {
        if (declared && end > failSince) {
            val r = reason?.takeIf { it != DishReason.UNKNOWN }
            sink.onOutageEnd(Outage(failSince, end, cause(), r?.key.orEmpty()))
        }
        failSince = 0
        declared = false
        reason = null
    }

    private fun flush() {
        if (sent > 0) sink.onMinute(
            Minute(
                minute, covered, sent, lost, pings.avg(), pings.maxOrNull(), jitter(pings), gws.avg(), downs.avg(), ups.avg(),
            )
        )
        covered = 0; sent = 0; lost = 0
        pings.clear(); gws.clear(); downs.clear(); ups.clear()
    }

    companion object {
        const val DECLARE = 5_000L
        const val GAP = 30_000L

        fun List<Float>.avg(): Float? = if (isEmpty()) null else average().toFloat()

        /** Snittet av forskjellen mellom én måling og den neste. */
        fun jitter(p: List<Float>): Float? = if (p.size < 2) null else p.zipWithNext { a, b -> abs(a - b) }.average().toFloat()

        /** Setter antennens egen forklaring på brudd appen har sett. Gir nytt brudd, eller null når ingenting endres. */
        fun refine(o: Outage, dish: List<DishOutage>): Outage? {
            if (o.fromDish || o.cause == Cause.WIFI || o.detail.isNotEmpty()) return null
            val d = dish.filter { it.reason != DishReason.UNKNOWN && o.overlaps(it.startMs, it.endMs) }.maxByOrNull { it.durationMs } ?: return null
            return o.copy(cause = d.reason.cause, detail = d.reason.key)
        }
    }
}
