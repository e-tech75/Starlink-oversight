package no.oversight.starlink.core

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MeterTest {
    /** 12 500 byte hvert 10. ms er 10 Mbit/s per strøm. */
    private fun part(bytes: AtomicLong) = repeat(10) { Thread.sleep(10); bytes.addAndGet(12_500) }

    @Test fun enkelteAvvisningerForkasterIkkeMaalingen() {
        val n = AtomicInteger()
        val clean = measureSpeed(4.0, 1.0, {}) { b, _ -> part(b) }
        val v = measureSpeed(4.0, 1.0, {}) { b, _ -> if (n.incrementAndGet() % 12 == 2) throw IOException("403"); part(b) }
        assertTrue(v > clean * 0.5f && v < clean * 1.1f, "uten avvisninger $clean, med $v")
    }

    @Test fun alleAvvistGirAarsaken() {
        val e = assertFailsWith<IOException> { measureSpeed(2.0, 0.5, {}) { _, _ -> throw IOException("fartstjeneren svarte 403") } }
        assertEquals("fartstjeneren svarte 403", e.message)
    }

    @Test fun ingenDataErEnFeil() { assertFailsWith<IOException> { measureSpeed(1.0, 0.2, {}) { _, _ -> Thread.sleep(50) } } }

    /** En tjener som bare godtar små filer, slik en VPN-adresse kan oppleve det. */
    @Test fun avvisteStoreFilerGirMindreFiler() {
        val no = AtomicInteger()
        val asked = java.util.concurrent.ConcurrentLinkedQueue<Int>()
        val v = measureSpeed(5.0, 2.0, {}) { b, _ ->
            val size = speedBytes(false, no.get())
            asked += size
            if (size > 10_000_000) { no.incrementAndGet(); throw IOException(speedRefusal(403)) }
            part(b)
        }
        assertTrue(v > 0)
        assertEquals(50_000_000, asked.first())
        assertEquals(10_000_000, asked.last())
    }

    @Test fun avslagForklares() {
        assertTrue("VPN" in speedRefusal(403))
        assertTrue("minutter" in speedRefusal(429) || "minutes" in speedRefusal(429))
        assertTrue("503" in speedRefusal(503))
    }
}
