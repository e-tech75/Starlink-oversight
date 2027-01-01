package no.oversight.starlink.core

import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.io.IOException
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreTest {
    private val now = 1_798_000_000_000L

    private fun statusBytes() = PbWriter().msg(2004) {
        msg(1) { text(1, "hemmelig-serienummer"); text(2, "rev4_prod3"); text(3, "2026.12.09.mr1"); int(8, 12); msg(1001) { int(2, 4) } }
        msg(2) { int(1, 7200) }
        float(1003, 0.02f)
        msg(1004) { float(1, 0.013f); float(4, 50_000f); bool(5, true) }
        msg(1005) { bool(9, true); bool(4, false); bool(18, true) }
        float(1007, 1.2e8f); float(1008, 1.5e7f); float(1009, 28.5f)
        msg(1014) { int(1, 6) }
        msg(1015) { bool(1, true); int(2, 11) }
        int(1016, 1000)
        msg(1027) { float(4, 170f); float(5, 60f); float(8, -175f); float(9, 64f) }
    }.build()

    @Test fun `leser status`() {
        val s = assertNotNull(DishParser.status(statusBytes()))
        assertEquals("rev4_prod3", s.hardware)
        assertEquals("programvareoppdatering" en "software update", s.bootReason)
        assertEquals(120f, s.downMbps)
        assertEquals(1.3f, s.obstructedPct, 0.001f)
        assertEquals(DishReason.OBSTRUCTED, s.outage)
        assertEquals(setOf(DishAlert.HEATING, DishAlert.SLOW_ETHERNET_100), s.alerts.toSet())
        val a = assertNotNull(s.alignment())
        assertEquals(15f, a.turn, 0.01f) // korteste vei over 180 grader
        assertEquals(4f, a.tilt, 0.01f)
        assertTrue("serienummer" !in s.toString())
    }

    @Test fun `ødelagte svar krasjer ikke`() {
        val ok = statusBytes()
        val r = Random(1)
        for (n in ok.indices) DishParser.status(ok.copyOf(n))
        repeat(5000) {
            val b = ok.copyOf()
            repeat(3) { b[r.nextInt(b.size)] = r.nextInt().toByte() }
            DishParser.status(b); DishParser.history(b, now); DishParser.map(b)
        }
        assertNull(DishParser.status(ByteArray(0)))
    }

    @Test fun `leser historikk, brudd i GPS-tid og forbruk`() {
        val start = now - 600_000
        val gpsNs = (start - (315_964_800L - 18) * 1000) * 1_000_000
        val b = PbWriter().msg(2006) {
            int(1, 1003)
            floats(1003, FloatArray(900) { 8e6f })
            floats(1004, FloatArray(900) { 8e5f })
            floats(1012, FloatArray(900) { if (it < 100) 0f else 50f })
            msg(1009) { int(1, 8); int(2, gpsNs); int(3, 4_500_000_000) }
            msg(1009) { int(1, 8); int(2, 5); int(3, 4_500_000_000) }
        }.build()
        val h = assertNotNull(DishParser.history(b, now))
        assertEquals(listOf(DishOutage(start, 4500, DishReason.NO_PINGS)), h.outages)
        assertEquals(50f, h.avgWatts)
        assertEquals(3_000_000L to 300_000L, h.bytesSince(1000))
        assertEquals(900_000_000L, h.bytesSince(0).first) // bufferen rommer bare 900 s
        assertEquals(900_000_000L, h.bytesSince(5000).first) // antennen har startet på nytt
    }

    @Test fun `leser hindringskart`() {
        val b = PbWriter().msg(2008) { int(1, 10); int(2, 10); floats(3, FloatArray(100) { if (it == 0) -1f else 1f }); int(6, 1) }.build()
        val m = assertNotNull(DishParser.map(b))
        assertTrue(m.northUp)
        assertEquals(-1f, m.cells[0])
        assertNull(DishParser.map(PbWriter().msg(2008) { int(1, 10); int(2, 11); floats(3, FloatArray(100)) }.build()))
    }

    @Test fun `spør antennen over HTTP2 uten kryptering`() {
        MockWebServer().use { srv ->
            srv.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
            val msg = statusBytes()
            srv.enqueue(MockResponse().setHeader("Content-Type", "application/grpc").setBody(Buffer().writeByte(0).writeInt(msg.size).write(msg)))
            srv.enqueue(MockResponse().setHeader("grpc-status", "7"))
            val c = DishClient(url = srv.url("/SpaceX.API.Device.Device/Handle"))
            assertEquals(28.5f, c.status().pingMs)
            // Nøyaktig de samme bytene som Linjevakt sender for get_status.
            assertContentEquals(byteArrayOf(0, 0, 0, 0, 3, 0xE2.toByte(), 0x3E, 0), srv.takeRequest().body.readByteArray())
            assertFailsWith<IOException> { c.status() }
        }
    }

    private class Sink : EngineSink {
        val minutes = ArrayList<Minute>()
        val started = ArrayList<Cause>()
        val ended = ArrayList<Outage>()
        override fun onMinute(m: Minute) { minutes += m }
        override fun onOutageStart(start: Long, cause: Cause) { started += cause }
        override fun onOutageEnd(o: Outage) { ended += o }
    }

    private val t0 = now / 60_000 * 60_000
    private fun up(s: Int) = Sample(t0 + s * 1000L, true, 30f, 4f, true)
    private fun down(s: Int, gw: Float? = 4f) = Sample(t0 + s * 1000L, true, null, gw, true)

    @Test fun `ett tapt svar er ikke brudd`() {
        val k = Sink(); val e = Engine(k)
        e.tick(up(0)); e.tick(down(3)); e.tick(up(6)); e.stop()
        assertTrue(k.ended.isEmpty())
        assertEquals(1, k.minutes.single().lost)
        assertEquals(6000, k.minutes.single().coveredMs)
    }

    @Test fun `brudd får årsak fra antennen`() {
        val k = Sink(); val e = Engine(k)
        e.tick(up(0)); e.tick(down(3)); e.onDish(t0 + 4000, DishStatus(outage = DishReason.OBSTRUCTED))
        e.tick(down(6)); e.tick(down(9)); e.tick(up(12))
        assertEquals(listOf(Cause.OBSTRUCTED), k.started)
        val o = k.ended.single()
        assertEquals(9000, o.durationMs)
        assertEquals("sikten er hindret", o.detail)
    }

    @Test fun `skiller ruter, antenne og nettet utenfor`() {
        fun run(gw: Float?, dish: DishStatus?): Cause {
            val k = Sink(); val e = Engine(k)
            e.tick(up(0))
            for (s in 3..12 step 3) { e.tick(down(s, gw)); e.onDish(t0 + s * 1000L + 500, dish) }
            e.tick(up(15))
            return k.ended.single().cause
        }
        assertEquals(Cause.ROUTER, run(null, null))
        assertEquals(Cause.DISH, run(4f, null))
        assertEquals(Cause.BEYOND, run(4f, DishStatus()))
    }

    @Test fun `dvale og tapt wifi blir ikke linjebrudd`() {
        val k = Sink(); val e = Engine(k)
        e.tick(up(0)); e.tick(up(3)); e.tick(up(600)) // sov i ti minutter
        assertTrue(k.ended.isEmpty())
        e.tick(Sample(t0 + 603_000, false, null)); e.tick(Sample(t0 + 620_000, false, null)); e.tick(up(640))
        e.tick(up(643)); e.stop()
        assertEquals(Cause.WIFI, k.ended.single().cause)
        assertEquals(37_000, k.ended.single().durationMs)
        assertEquals(6000, k.minutes.sumOf { it.coveredMs })
    }

    @Test fun `antennens logg forklarer brudd i etterkant`() {
        val o = Outage(t0, t0 + 10_000, Cause.BEYOND)
        val r = Engine.refine(o, listOf(DishOutage(t0 - 1000, 9000, DishReason.NO_DOWNLINK)))
        assertEquals(Cause.STARLINK_NET, r?.cause)
        assertNull(Engine.refine(o, listOf(DishOutage(t0 + 60_000, 9000, DishReason.NO_DOWNLINK))))
        assertNull(Engine.refine(o.copy(cause = Cause.WIFI), listOf(DishOutage(t0, 9000, DishReason.NO_DOWNLINK))))
    }

    @Test fun `rapporten holder hjemmefeil utenfor`() {
        val mm = List(100) { Minute(t0 + it * 60_000L, 60_000, 20, 0, 30f, 40f, 5f, 3f, 1f, 1f) }
        val oo = listOf(
            Outage(t0, t0 + 60_000, Cause.OBSTRUCTED), Outage(t0 + 600_000, t0 + 660_000, Cause.ROUTER),
            Outage(t0, t0 + 58_000, Cause.OBSTRUCTED, fromDish = true), Outage(t0 + 900_000, t0 + 904_000, Cause.STARLINK_NET, fromDish = true),
        )
        val s = Summary.of(t0, t0 + 6_000_000, mm, oo, listOf(Speed(t0, 200f, 20f, 30f)))
        assertEquals(99f, s.uptimePct!!, 0.001f)
        assertEquals(1, s.outages.size); assertEquals(1, s.homeOutages.size); assertEquals(1, s.dishOnly.size)
        assertEquals(Grade.OK, s.verdict(0.5f))
        val txt = Text.report(s, LineLog("Fiber", t0, t0), "", ZoneOffset.UTC)
        assertTrue("LINJERAPPORT: Fiber" in txt && "Sikt" !in txt, txt)
        assertTrue("Linje: Fiber" in txt, txt)
        assertEquals(listOf(LineKind.STARLINK, LineKind.FIBER, LineKind.OTHER), listOf(LineLog("Hytta", 0, 0, 1f), LineLog("test1fiber", 0, 0), LineLog("Dagens linje", 0, 0)).map { it.kind })
        assertTrue("Oppetid: 99,00 %" in txt, txt)
        assertTrue("Utarbeidet av" !in txt)
        assertTrue("stikkprøve" !in txt)
        for ((n, word) in listOf(1 to "1 stikkprøve mens", 12 to "12 stikkprøver mens")) assertTrue(word in Text.report(s.copy(checks = n), LineLog("Fiber", t0, t0), "", ZoneOffset.UTC))
        assertEquals(Grade.NONE, Summary.of(t0, t0 + 1, emptyList(), emptyList(), emptyList()).verdict(null))
        assertEquals("99,99 %", Text.uptime(99.996f))
        assertEquals(5, Text.csv(oo).trim().lines().size)
        assertTrue("60,0;Hindring i sikten;" in Text.csv(oo, ZoneOffset.UTC, comma = true))
        assertTrue("60.0,Hindring i sikten," in Text.csv(oo, ZoneOffset.UTC, comma = false))
    }

    @Test fun `været vises i enhetene der brukeren bor`() {
        fun all(r: String) = Units(r).run { listOf(temp(-0.4f), temp(20f), rain(3f), wind(10f)) }
        assertEquals(listOf("0°", "20°", "3,0 mm", "10 m/s"), all("NO"))
        english {
            assertEquals(listOf("31°", "68°", "0.12 in", "22 mph"), all("US"))
            assertEquals(listOf("0°", "20°", "3.0 mm", "22 mph"), all("GB"))
            assertEquals(listOf("0°", "20°", "3.0 mm", "36 km/h"), all("DE"))
        }
    }

    @Test fun `svakt signal forklares med været bare når det er meldt nedbør`() {
        fun title(a: DishAlert, symbol: String?) = a.explain(symbol?.let { Weather(0, 1f, 1f, 3f, it) }).first.no
        assertEquals("Svakere signal, trolig været", title(DishAlert.LOW_SIGNAL, "lightsleet"))
        assertEquals("Svakere signal, trolig været", title(DishAlert.LOW_SIGNAL, "snowshowers_night"))
        assertEquals(DishAlert.LOW_SIGNAL.names.no, title(DishAlert.LOW_SIGNAL, "cloudy"))
        assertEquals(DishAlert.LOW_SIGNAL.names.no, title(DishAlert.LOW_SIGNAL, null))
        assertEquals(DishAlert.WATER_DISH.names.no, title(DishAlert.WATER_DISH, "rain"))
        assertTrue("sludd" in DishAlert.LOW_SIGNAL.explain(Weather(0, 1f, 1f, 3f, "sleet")).second.no)
    }

    @Test fun `en oppdatering omtales ikke som en feil på antennen`() {
        val o = Outage(0, 52_000, Cause.DISH, DishReason.UPDATED.key)
        assertTrue(o.updated && o.title == "Programvareoppdatering" && "kabel" !in o.advice)
        assertEquals("Antennen", Outage(0, 52_000, Cause.DISH, DishReason.BOOTING.key).title)
        assertEquals("antennen oppdaterte seg", DishReason.show(o.detail))
    }

    private fun <T> english(f: () -> T): T { Lang.english = true; try { return f() } finally { Lang.english = false } }

    @Test fun `alt i kjernen finnes på engelsk`() {
        fun all() = Cause.entries.flatMap { listOf(it.title, it.advice) } + DishReason.entries.map { it.text } +
            DishAlert.entries.flatMap { listOf(it.title, it.advice) } + Grade.entries.map { it.label }
        val no = all()
        val en = english { all() }
        for ((a, b) in no.zip(en)) { assertTrue(a != b, a); assertTrue(b.none { it in "æøåÆØÅ" }, b) }
        // Feltene i CSV-fila skilles med komma eller semikolon.
        for (t in no + en) if (t in DishReason.entries.map { it.text } || t in Cause.entries.map { it.title }) assertTrue(',' !in t && ';' !in t, t)
        val d = DemoDish.seed(now)
        val s = Summary.of(now - 7 * 86_400_000L, now, d.minutes, d.outages, d.speeds)
        val txt = english { Text.report(s.copy(checks = 3), LineLog("Starlink", 0, 0, 0.7f, "rev4"), "", ZoneOffset.UTC) + Text.compare(LineLog("Fiber", 0, 0) to s, LineLog("Starlink", 0, 0, 0.7f) to s) + Text.csv(d.outages) }
        assertTrue(txt.none { it in "æøåÆØÅ" }, txt)
        assertTrue("Uptime: 99." in txt && "Verdict: Good" in txt, txt)
    }

    @Test fun `to logger står i rette kolonner`() {
        val d = DemoDish.seed(now)
        fun part(from: Int, to: Int) = Summary.of(now - from * 86_400_000L, now - to * 86_400_000L, d.minutes, d.outages, d.speeds)
        val txt = Text.compare(LineLog("Fiber", 0, 0) to part(7, 4), LineLog("Starlink", 0, 0, 5f) to part(3, 0), "Ola", ZoneOffset.UTC)
        val rows = txt.lines().dropWhile { it.isNotEmpty() }.drop(1).filter { it.isNotEmpty() }
        val col = rows.first().indexOf("Starlink")
        assertTrue(rows.all { it[col - 1] == ' ' && it[col] != ' ' }, txt)
        assertTrue(Regex("Vurdering +Bra +Ikke bra").containsMatchIn(txt), txt) // sikten teller bare for den som har antenne
        assertEquals("linjerapport-fiber-pa-hytta-2026-12-23.txt", Text.fileName("linjerapport", "Fiber på /hytta/", now, "txt", ZoneOffset.UTC))
    }

    @Test fun `lagret tekst følger språket`() {
        val o = Outage(t0, t0 + 1, Cause.OBSTRUCTED, "sikten er hindret") // slik 0.2.16 lagret det
        assertEquals("the view is obstructed", english { DishReason.show(o.detail) })
        assertEquals("", DishReason.show(""))
        assertTrue(Regex("""\d+ [A-Z][a-z]+ \d\d:\d\d:\d\d""").matches(english { Text.stamp(t0) }))
        val w = "Over: treg kabel" en "Cleared: slow cable"
        assertEquals(w, Words.unpack(w.pack()))
        assertEquals("gammel hendelse", english { Words.unpack("gammel hendelse").text })
    }

    @Test fun `kjenner igjen nyere utgivelser`() {
        assertTrue(Version.isNewer("v0.2.10", 9))
        assertTrue(!Version.isNewer("v0.2.9", 9))
        for (bad in listOf("", "0.2.10", "v0.2", "v0.2.10-beta", "v0.2.99999999999")) assertNull(Version.build(bad), bad)
    }

    @Test fun `demotallene er brukbare`() {
        val d = DemoDish.seed(now)
        val s = Summary.of(now - 7 * 86_400_000L, now, d.minutes, d.outages, d.speeds)
        assertEquals(Grade.GOOD, s.verdict(0.7f), Text.report(s, LineLog("", 0, 0)))
    }
}
