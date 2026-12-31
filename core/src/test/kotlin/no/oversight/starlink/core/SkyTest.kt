package no.oversight.starlink.core

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkyTest {
    private val n = 40
    /** Alt er fri sikt, unntatt ruter der [bad] sier noe annet. dx er mot høyre i kartet, dy er nedover. */
    private fun map(northUp: Boolean = true, bad: (Float, Float) -> Boolean) = ObstructionMap(n, n, FloatArray(n * n) { i ->
        val dx = i % n + 0.5f - n / 2; val dy = i / n + 0.5f - n / 2
        if (hypot(dx, dy) > n / 2) -1f else if (bad(dx, dy)) 0f else 1f
    }, northUp)

    @Test fun `hindringen får riktig himmelretning`() {
        assertEquals("nord", map { x, y -> y < -12 && x in -5f..5f }.blockedToward())
        assertEquals("øst", map { x, y -> x > 12 && y in -5f..5f }.blockedToward())
        assertEquals("sørvest", map { x, y -> x in -14f..-8f && y in 8f..14f }.blockedToward())
        assertNull(map { x, y -> hypot(x, y) > 15 }.blockedToward()) // hele veien rundt
        assertNull(map { _, _ -> false }.blockedToward())
        assertNull(map(northUp = false) { _, y -> y < -12 }.blockedToward())
    }

    @Test fun `kuppelen ligger på en kule over horisonten`() {
        val p = map { x, y -> x > 12 && y in -5f..5f }.dome()
        assertTrue(p.size > 200)
        assertTrue(p.all { val r = it.x * it.x + it.y * it.y + it.z * it.z; r in 0.99f..1.01f && it.z > 0.1f })
        assertTrue(p.filter { it.blocked }.let { b -> b.isNotEmpty() && b.all { it.x > 0.5f } })
        assertTrue(ObstructionMap(n, n, FloatArray(n * n) { -1f }, true).dome().isEmpty())
    }

    @Test fun `retningsvektor`() {
        val v = skyVector(90f, 0f)
        assertTrue(v.x > 0.99f && kotlin.math.abs(v.y) < 0.01f && kotlin.math.abs(v.z) < 0.01f)
        assertTrue(skyVector(0f, 90f).z > 0.99f)
    }

    @Test fun `stor dreining betyr lite når antennen peker høyt`() {
        val high = DishStatus(azimuth = 350f, elevation = 70f, wantAzimuth = 0f, wantElevation = 70f).alignment()!!
        assertEquals(10f, high.turn, 0.01f)
        assertEquals(3.4f, high.off, 0.1f)
        assertTrue(high.good)
        val low = DishStatus(azimuth = 350f, elevation = 30f, wantAzimuth = 0f, wantElevation = 30f).alignment()!!
        assertTrue(!low.good && low.off > 8)
    }
}
