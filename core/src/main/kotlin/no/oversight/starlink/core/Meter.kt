package no.oversight.starlink.core

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Måler farten over flere strømmer i [seconds] sekunder, der de første [warmup] ikke telles.
 * Fartstjeneren avviser av og til enkelte forespørsler. En strøm som blir avvist, venter litt og prøver igjen, høyst
 * [TRIES] ganger på rad, mens de andre fortsetter. Målingen feiler bare når det ikke kom fram nok til å regne ut en fart.
 */
fun measureSpeed(seconds: Double, warmup: Double, progress: (Float) -> Unit, streams: Int = 4, work: (AtomicLong, Long) -> Unit): Float {
    val bytes = AtomicLong()
    val start = System.nanoTime()
    val until = start + (seconds * 1e9).toLong()
    val alive = AtomicInteger(streams)
    val error = java.util.concurrent.atomic.AtomicReference<IOException>()
    val threads = List(streams) {
        thread(isDaemon = true) {
            var failed = 0
            while (System.nanoTime() < until && failed < TRIES) {
                try { work(bytes, until); failed = 0 } catch (e: IOException) {
                    if (System.nanoTime() >= until) break
                    error.set(e)
                    failed++
                    Thread.sleep(400L * failed)
                }
            }
            alive.decrementAndGet()
        }
    }
    var warm = -1L
    var warmAt = start
    var speed = 0f
    while (System.nanoTime() < until && alive.get() > 0) {
        Thread.sleep(250) // skjermen tegnes på nytt for hver runde
        val t = System.nanoTime()
        if (warm < 0 && t - start >= warmup * 1e9) { warmAt = t; warm = bytes.get(); continue }
        speed = (bytes.get() - maxOf(warm, 0)) * 8f / ((t - warmAt) / 1e9f) / 1e6f
        progress(speed)
    }
    val enough = warm >= 0 && speed > 0 && System.nanoTime() - warmAt >= (seconds - warmup) * 1e9 / 4
    threads.forEach { it.join(6000) }
    if (!enough) throw error.get() ?: IOException(tr("ingen data kom fram", "no data got through"))
    return speed
}

private const val TRIES = 4
