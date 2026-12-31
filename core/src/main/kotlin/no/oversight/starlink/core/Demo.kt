package no.oversight.starlink.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Oppdiktede tall, så appen kan prøves før antennen er på plass. Lagres aldri sammen med ekte målinger. */
class DemoDish(private val now: () -> Long = System::currentTimeMillis) : DishSource {
    private val rnd = Random(7)

    /** Et kort brudd hvert fjerde minutt, så varsler og årsaker kan ses i bruk. */
    fun down(t: Long = now()) = t / 1000 % 240 in 200..211

    override fun status(): DishStatus {
        val t = now() / 1000.0
        val wave = (sin(t / 40) + 1) / 2
        return DishStatus(
            hardware = "demo", software = "demo", bootCount = 4, bootReason = "programvareoppdatering" en "software update", uptimeS = 190_000,
            pingMs = (29 + 6 * wave + rnd.nextDouble(4.0)).toFloat(), lossPct = 0f,
            downMbps = (18 + 90 * wave + rnd.nextDouble(12.0)).toFloat(), upMbps = (3 + 9 * wave + rnd.nextDouble(2.0)).toFloat(),
            outage = if (down()) DishReason.OBSTRUCTED else null,
            obstructedPct = 0.7f, obstructedNow = down(), obstructionValidS = 93_000f,
            alerts = listOf(DishAlert.HEATING), ethernetMbps = 1000, gpsOk = true, gpsSats = 14, signalOk = true,
            azimuth = -9f, elevation = 63f, wantAzimuth = 3f, wantElevation = 66f,
        )
    }

    override fun history(): DishHistory {
        val n = 900
        val c = now() / 1000
        return DishHistory(c, FloatArray(n) { 4e7f }, FloatArray(n) { 5e6f }, FloatArray(n) { 48f + it % 9 }, emptyList())
    }

    override fun map(): ObstructionMap {
        val n = 123
        val mid = n / 2f
        val cells = FloatArray(n * n) { i ->
            val dx = i % n - mid
            val dy = i / n - mid
            val r = hypot(dx, dy + 8) // antennen heller mot nord, så lavt i sør blir ikke målt
            val tree = hypot(dx + 38 * cos(PI / 5).toFloat(), dy + 38 * sin(PI / 5).toFloat())
            when { r > 53 -> -1f; tree < 11 -> 0f; else -> 1f }
        }
        return ObstructionMap(n, n, cells, true)
    }

    companion object {
        class Seed(val minutes: List<Minute>, val outages: List<Outage>, val speeds: List<Speed>, val weather: List<Weather>)

        fun seed(nowMs: Long, days: Int = 7): Seed {
            val r = Random(42)
            val start = nowMs / 60_000 * 60_000 - days * 86_400_000L
            val outages = List(days * 3) {
                val cause = listOf(Cause.OBSTRUCTED, Cause.STARLINK_NET, Cause.STARLINK_NET, Cause.DISH, Cause.ROUTER)[r.nextInt(5)]
                val s = start + r.nextLong(days * 86_400_000L - 600_000)
                Outage(s, s + 6_000 + r.nextLong(if (cause == Cause.DISH) 240_000 else 35_000), cause)
            }.sortedBy { it.start }
            val minutes = List(days * 1440) { i ->
                val t = start + i * 60_000L
                val hour = i % 1440 / 60.0
                val busy = maxOf(0.0, sin((hour - 14) / 10 * PI)).takeIf { hour in 14.0..24.0 } ?: 0.0
                val ping = (31 + 13 * busy + r.nextDouble(6.0)).toFloat()
                Minute(t, 60_000, 20, if (r.nextInt(60) == 0) 1 else 0, ping, ping * 1.8f, (5 + 6 * busy + r.nextDouble(3.0)).toFloat(),
                    (3 + r.nextDouble(2.0)).toFloat(), (15 + 60 * busy).toFloat(), (3 + 5 * busy).toFloat())
            }
            val speeds = List(days * 3) { i ->
                val evening = i % 3 == 2
                Speed(start + i * 8 * 3_600_000L + 4 * 3_600_000L, (if (evening) 145 else 215) + r.nextInt(50).toFloat(), 18 + r.nextInt(14).toFloat(), 30f + r.nextInt(8))
            }
            // Sludd i timene der annethvert brudd kom, og om noen timer, så demoen viser hva været kan bety.
            val now = Weather.hour(nowMs)
            val wet = outages.filterIndexed { i, _ -> i % 2 == 0 }.map { Weather.hour(it.start) }.toSet() + (3..6).map { now + it * Weather.HOUR }
            val weather = List(days * 24 + 25) { i ->
                val t = now + (i - days * 24) * Weather.HOUR
                val sleet = t in wet
                Weather(t, if (sleet) 0.6f else (1 + 2 * sin(i / 24.0 * 2 * PI)).toFloat(), if (sleet) 1.2f else 0f, 4f + i % 5, if (sleet) "sleet" else if (i % 7 < 3) "cloudy" else "partlycloudy_day")
            }
            return Seed(minutes, outages, speeds, weather)
        }
    }
}
