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
}
