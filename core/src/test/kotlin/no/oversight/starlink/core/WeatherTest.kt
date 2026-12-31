package no.oversight.starlink.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeatherTest {
    private val h = Weather.HOUR
    private val t0 = 1_800_000_000_000L / h * h
    private fun w(symbol: String, temp: Float = 0f, rain: Float = 1f, wind: Float = 3f, t: Long = t0) = Weather(t, temp, rain, wind, symbol)

    @Test fun `bare vær som kan merkes teller`() {
        assertEquals(Rough.SLEET, w("lightsleetshowers_day").rough)
        assertEquals(Rough.WET_SNOW, w("snow", 0.4f).rough)
        assertNull(w("heavysnow", -6f).rough)
        assertEquals(Rough.HEAVY_RAIN, w("rain", 5f, 3.2f).rough)
        assertNull(w("lightrain", 5f, 0.4f).rough)
        assertEquals(Rough.WIND, w("clearsky_night", wind = 15f).rough)
        assertEquals(Sky.THUNDER, w("rainandthunder").sky)
    }

    private fun sum(outages: List<Outage>, speeds: List<Speed>, weather: List<Weather>) =
        Summary.of(t0, t0 + 4 * h, List(240) { Minute(t0 + it * 60_000L, 60_000, 20, 0, 30f, 40f, 5f, 3f, null, null) }, outages, speeds, weather)

    @Test fun `loggen sier fra når brudd og lav fart falt sammen med været`() {
        val weather = List(5) { w(if (it == 1) "sleet" else "cloudy", t = t0 + it * h) }
        val outages = listOf(10L, 70, 80).map { Outage(t0 + it * 60_000, t0 + it * 60_000 + 20_000, Cause.STARLINK_NET) }
        val speeds = listOf(65 to 60f, 100 to 70f, 5 to 200f, 200 to 210f).map { (m, d) -> Speed(t0 + m * 60_000L, d, 20f, 30f) }
        val s = sum(outages, speeds, weather)
        assertEquals("2 av 3 brudd kom mens det var meldt sludd (1 av 4 timer).", s.weatherNotes(LineKind.STARLINK)[0])
        assertTrue(s.weatherNotes(LineKind.STARLINK)[1].startsWith("Fart ned i slikt vær: 65 Mbit/s, ellers 205"))
        val text = Text.report(s, LineLog("Starlink", s.from, s.to))
        assertTrue("Vær (varsel fra Meteorologisk institutt)" in text && ", meldt sludd" in text, text)
        assertTrue(sum(outages.take(1), speeds.drop(2), weather).weatherNotes(LineKind.STARLINK).isEmpty())
        assertTrue(s.weatherNotes(LineKind.FIBER).isEmpty())
        val fiber = Text.report(s, LineLog("Fiber", s.from, s.to))
        assertTrue("Vær" !in fiber && "meldt" !in fiber, fiber)
    }

    @Test fun `demoen viser været`() = assertTrue(DemoDish.seed(t0 + 1234).let { d -> Summary.of(t0 - 3 * 24 * h, t0, d.minutes, d.outages, d.speeds, d.weather) }.weatherNotes(LineKind.STARLINK).isNotEmpty())
}
