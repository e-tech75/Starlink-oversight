package no.oversight.starlink

import kotlin.test.assertFalse
import no.oversight.starlink.core.Words
import no.oversight.starlink.core.DishAlert
import no.oversight.starlink.core.Cause
import no.oversight.starlink.core.Day
import no.oversight.starlink.core.DemoDish
import no.oversight.starlink.core.DishOutage
import no.oversight.starlink.core.DishReason
import no.oversight.starlink.core.IOException
import no.oversight.starlink.core.Lang
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.LineLog
import no.oversight.starlink.core.Minute
import no.oversight.starlink.core.Outage
import no.oversight.starlink.core.Summary
import no.oversight.starlink.core.Text
import no.oversight.starlink.core.Weather
import no.oversight.starlink.core.Zone
import no.oversight.starlink.core.en
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDefaults
import platform.Foundation.timeZoneWithName
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Det iOS gjør på sin egen måte, skal gi samme svar som Android. */
class PlatformTest {
    private val oslo = Zone.timeZoneWithName("Europe/Oslo")!!
    private val net = Net(0u, null, 1)

    @AfterTest fun norsk() { Lang.english = false }

    @Test fun tidOgTall() {
        val t = 1_798_580_118_185L // 29. desember 2026 21:35:18 UTC
        assertEquals("29. des. 22:35:18", Text.stamp(t, oslo))
        assertEquals("99,99 %", Text.uptime(99.996f))
        assertEquals("1234,6 ms", Text.num(1234.56f, "ms", 1))
        assertEquals("1,5 GB", Text.bytes(1_500_000_000))
        assertEquals("2026-12-29" to 22, Day.of(t, oslo).toString() to Day.hour(t, oslo))
        assertEquals(23 * 3_600_000L, (Day.parse("2026-03-29") + 1).startMs(oslo) - Day.parse("2026-03-29").startMs(oslo))
        Lang.english = true
        assertEquals("29 Dec 22:35:18", Text.stamp(t, oslo))
        assertEquals("99.99%", Text.uptime(99.996f))
    }

    @Test fun hendelser() {
        fun e(t: Long, w: Words) = Event(t, w, "" en "")
        val wait = DishAlert.INSTALL_PENDING
        val log = listOf(e(6, wait.names), e(5, wait.over), e(4, "Antennen startet på nytt" en "Dish restarted"), e(3, wait.names), e(2, wait.names), e(1, wait.names))
        assertEquals(listOf(6L, 5L, 4L, 1L), log.withoutRepeats().map { it.t })
        assertEquals(listOf(true, false, true), listOf(4L, 5L, 7L).map { log.waiting(wait, it) })
        assertFalse(emptyList<Event>().waiting(wait, 9))
    }

    @Test fun database() {
        val path = NSTemporaryDirectory() + "test.db"
        listOf("", "-wal", "-journal", "-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        var sql = Sql(path)
        Db(sql).run {
            add(Minute(60_000, 60_000, 20, 1, 30f, 40f, null, 3f, 1f, 2f))
            add(Minute(60_000, 30_000, 10, 0, 40f, 50f, 5f, 3f, 1f, 2f))
            add(Outage(100_000, 110_000, Cause.BEYOND))
            mergeDish(listOf(DishOutage(101_000, 8_000, DishReason.NO_SATS)))
            add(Event(5, "Hei" en "Hi", "Ø" en "O"))
            add(Weather(0, 0.4f, null, 6f, "sleet")); add(Weather(0, 0.5f, 1.1f, 6f, "sleet"))
            addUsage(Day.parse("2026-12-29"), 5_000_000_000, 7); addUsage(Day.parse("2026-12-29"), 1, 1)
        }
        sql.close()
        sql = Sql(path) // alt skal være der etter omstart
        Db(sql).run {
            val m = minutes(0, 100_000).single()
            assertEquals(listOf<Any?>(90_000L, 30, 1, 35f, 50f, 5f), listOf(m.coveredMs, m.sent, m.lost, m.ping, m.pingMax, m.jitter))
            assertEquals(Cause.STARLINK_NET, outages(0, 200_000).first { !it.fromDish }.cause)
            assertEquals("Ø" en "O", events(5).single().text)
            assertEquals(Usage(Day.parse("2026-12-29"), 5_000_000_001, 8), usage(3).single())
            assertEquals(Weather(0, 0.5f, 1.1f, 6f, "sleet"), weather(1000, 100_000).single())
            assertFailsWith<IllegalStateException> { sql.tx { add(Outage(1, 2, Cause.DISH)); error("avbrutt") } }
            assertEquals(2, outages(0, 200_000).size)
            DemoDish.seed(1_798_580_118_185L).let { seed(it.minutes, it.outages, it.speeds, it.weather) }
            assertTrue(Summary.of(0, Long.MAX_VALUE, minutes(0, Long.MAX_VALUE), outages(0, Long.MAX_VALUE), speeds(0, Long.MAX_VALUE)).enough)
            clear()
            // Omstarten kl. 03: nedstenging og oppstart er samme oppdatering. Strømbruddet en time før er det ikke.
            val t = 10_000_000L
            val night = listOf(DishOutage(t - 3_600_000, 50_000, DishReason.BOOTING), DishOutage(t - 60_000, 44_000, DishReason.INHIBIT_RF), DishOutage(t + 5_000, 52_000, DishReason.BOOTING), DishOutage(t + 70_000, 9_000, DishReason.SKY_SEARCH))
            mergeDish(night); markUpdate(t); mergeDish(night)
            assertEquals(listOf(false, true, true, false), outages(0, 2 * t).map { it.updated })
            clear()
            assertTrue(minutes(0, Long.MAX_VALUE).isEmpty())
        }
        sql.close()
    }

    /** Det iOS starter i bakgrunnen: måler kort, leser antennen, lagrer, og stopper av seg selv. */
    @Test fun stikkproeve() {
        val d = NSUserDefaults(suiteName = "test-check")
        listOf("demo", "test_start", "any_network", "checks", "place").forEach(d::removeObjectForKey)
        listOf("", "-wal", "-journal", "-shm").forEach { NSFileManager.defaultManager.removeItemAtPath(NSTemporaryDirectory() + "check-oversight.db" + it, null) }
        val m = Monitor({ Sql(NSTemporaryDirectory() + "check-$it") }, Settings(Prefs(d)), LanWatcher(), Alerts()) { null }
        runBlocking { m.check(12_000) }
        val s = m.db.minutes(0, Long.MAX_VALUE)
        assertTrue(s.sumOf { it.coveredMs } in 3_000..15_000 && s.any { it.ping != null }, "$s ${m.live.value}")
        assertEquals("fake_dish", m.live.value.dish?.hardware)
        assertEquals(1, m.db.checks(0, Long.MAX_VALUE))
        assertEquals(Mode.STOPPED, m.live.value.mode)
        val sent = s.sumOf { it.sent }
        runBlocking { delay(4_000) }
        assertEquals(sent, m.db.minutes(0, Long.MAX_VALUE).sumOf { it.sent }, "Målingen gikk videre")
    }

    @Test fun innstillinger() {
        val d = NSUserDefaults(suiteName = "test")
        listOf("logs", "test_start", "any_network", "line", "weather", "place").forEach(d::removeObjectForKey)
        val s = Settings(Prefs(d))
        assertEquals(emptyList(), s.logs)
        assertEquals(false to 0L, s.anyNetwork to s.testStart)
        assertEquals(Triple(null, null, null), Triple(s.line, s.weather, s.place))
        s.line = LineKind.FIBER; s.weather = false; s.place = "59.91,10.75"
        assertEquals(Triple(LineKind.FIBER, false, "59.91,10.75"), Triple(s.line, s.weather, s.place))
        s.place = null; s.weather = null
        assertEquals(null to null, s.weather to s.place)
        val logs = listOf(LineLog("Fiber «hjemme»", 1_798_580_118_185L, 1_798_590_118_185L), LineLog("Starlink", 1, 2, 0.5f, "rev4"), LineLog("Hytta", 3, 4, kind = LineKind.STARLINK))
        s.logs = logs; s.anyNetwork = true; s.testStart = 1_798_580_118_185L
        Settings(Prefs(d)).let { assertEquals(Triple(logs, true, 1_798_580_118_185L), Triple(it.logs, it.anyNetwork, it.testStart)) }
    }

    @Test fun antenne() {
        val c = dishSource(net)
        assertEquals("fake_dish" to 31f, c.status().let { it.hardware to it.pingMs })
        assertEquals(52f, c.history().avgWatts)
        assertContentEquals(DemoDish().map().cells.map { if (it < 0) -1f else 1f }.toFloatArray(), c.map()!!.cells) // samme kart, men uten hindringer
        assertFailsWith<IOException> { TcpPipe(net, "192.168.100.1", 9) }
    }

    @Test fun vaer() {
        val svar = """{"properties":{"timeseries":[
            {"time":"2026-12-31T12:00:00Z","data":{"instant":{"details":{"air_temperature":0.3,"wind_speed":5.2}},"next_1_hours":{"summary":{"symbol_code":"sleet"},"details":{"precipitation_amount":1.4}}}},
            {"time":"2027-01-03T12:00:00Z","data":{"instant":{"details":{"air_temperature":-2.0}},"next_6_hours":{"summary":{"symbol_code":"snow"},"details":{}}}}]}}"""
        assertEquals(listOf(Weather(1_798_718_400_000, 0.3f, 1.4f, 5.2f, "sleet")), Met.parse(svar))
        assertEquals(1_798_718_400_000, Met.httpDate("Thu, 31 Dec 2026 12:00:00 GMT"))
        assertEquals("59.91,-10.75", roundPlace(59.9139, -10.7522))
        // Ekte svar, og at et uendret varsel ikke hentes på nytt.
        val first = runBlocking { Met.get("59.91,10.75", null) }
        assertTrue(first.hours.size > 24 && first.expires > 0, "${first.hours.size} timer, utløper ${first.expires}")
        assertTrue(runBlocking { Met.get("59.91,10.75", first.modified) }.expires > 0)
    }

    @Test fun svartid() {
        assertTrue(assertNotNull(Probe.connect(net, "1.1.1.1", 443)) in 0.1f..950f)
        assertNotNull(Probe.connect(net, "192.168.100.1", 9), "et avslag er også et svar")
        assertNull(Probe.connect(net, "192.0.2.1", 443))
    }
}
