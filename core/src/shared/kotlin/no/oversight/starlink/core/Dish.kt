package no.oversight.starlink.core

import kotlin.math.PI
import kotlin.math.acos

/** Hvor feilen ligger. Rekkefølgen lagres ikke, bare navnet. */
enum class Cause(private val names: Words, private val help: Words) {
    OBSTRUCTED("Hindring i sikten" en "Obstructed view", "Noe står i veien for antennen. Se sikten i kartet under Antenne, og flytt eller løft den." en "Something is in the way of the dish. Check the sky map under Dish, then move or raise it."),
    STARLINK_NET("Starlink-nettet" en "Starlink network", "Antennen mistet kontakten med satellitt eller bakkestasjon. Korte utfall er vanlige. Dokumenter dem hvis de kommer ofte." en "The dish lost contact with a satellite or ground station. Short dropouts are normal. Document them if they happen often."),
    DISH("Antennen" en "Dish", "Antennen startet på nytt, sov eller var uten strøm. Sjekk strøm og kabel hvis det gjentar seg." en "The dish restarted, was asleep or had no power. Check the power and cable if it keeps happening."),
    ROUTER("Ruteren" en "Router", "Ruteren svarte ikke. Sjekk strømmen til ruteren, og avstanden til enheten." en "The router did not respond. Check its power, and how far away this device is."),
    BEYOND("Utenfor antennen" en "Beyond the dish", "Antennen meldte ingen feil, men internett svarte ikke. Feilen lå trolig lenger ut i nettet." en "The dish reported no fault, but the internet did not respond. The fault was probably further out in the network."),
    WIFI("Enheten mistet nettverket" en "Device lost its network", "Denne enheten mistet Wi-Fi, eller ruteren var uten strøm. Regnes ikke som brudd på linja." en "This device lost Wi-Fi, or the router had no power. Not counted as a line outage."),
    UNKNOWN("Ukjent årsak" en "Unknown cause", "Årsaken kunne ikke slås fast." en "The cause could not be determined.");

    val title get() = names.text
    val advice get() = help.text

    /** Teller med når linja skal bedømmes. */
    val countsForLine get() = this != WIFI && this != ROUTER
}

/** Antennens egne årsakskoder, med forklaring og gruppe. */
enum class DishReason(val code: Int, private val words: Words, val cause: Cause) {
    UNKNOWN(0, "ukjent årsak" en "unknown cause", Cause.UNKNOWN),
    BOOTING(1, "antennen starter" en "the dish is starting", Cause.DISH),
    STOWED(2, "antennen er parkert" en "the dish is stowed", Cause.DISH),
    THERMAL_SHUTDOWN(3, "antennen er for varm" en "the dish is too hot", Cause.DISH),
    NO_SCHEDULE(4, "ingen tildelt satellitt" en "no satellite assigned", Cause.STARLINK_NET),
    NO_SATS(5, "ingen satellitt i sikte" en "no satellite in view", Cause.STARLINK_NET),
    OBSTRUCTED(6, "sikten er hindret" en "the view is obstructed", Cause.OBSTRUCTED),
    NO_DOWNLINK(7, "mistet signalet fra satellitten" en "lost the satellite signal", Cause.STARLINK_NET),
    NO_PINGS(8, "ikke svar fra bakkestasjonen" en "no reply from the ground station", Cause.STARLINK_NET),
    ACTUATOR_ACTIVITY(9, "antennen beveger seg" en "the dish is moving", Cause.DISH),
    CABLE_TEST(10, "antennen tester kabelen" en "the dish is testing the cable", Cause.DISH),
    SLEEPING(11, "antennen sover" en "the dish is asleep", Cause.DISH),
    SKY_SEARCH(13, "antennen leter etter satellitter" en "the dish is searching for satellites", Cause.STARLINK_NET),
    INHIBIT_RF(14, "senderen er slått av" en "the transmitter is off", Cause.DISH),
    /** Ikke antennens egen kode. Settes av appen når omstarten var en programvareoppdatering. */
    UPDATED(-1, "antennen oppdaterte seg" en "the dish updated itself", Cause.DISH);

    val text get() = words.text
    /** Det som lagres. Alltid det samme, uansett språk. */
    val key get() = words.no

    companion object {
        /** Teksten til en lagret nøkkel, på valgt språk. */
        fun show(key: String) = entries.firstOrNull { it.key == key }?.text ?: key
        fun of(code: Long) = entries.firstOrNull { it.code.toLong() == code } ?: UNKNOWN
    }
}

enum class DishAlert(val nr: Int, val names: Words, val help: Words, val serious: Boolean = true) {
    MOTORS_STUCK(1, "Motoren sitter fast" en "Motor stuck", "Se etter is eller noe som sperrer for bevegelsen." en "Look for ice or anything blocking its movement."),
    THERMAL_SHUTDOWN(2, "Antennen er for varm" en "Dish too hot", "Den har slått seg av, og starter selv når den er kjølt ned." en "It has shut down, and restarts by itself once it has cooled."),
    THERMAL_THROTTLE(3, "Antennen kjøler seg ned" en "Dish cooling down", "Den går saktere til temperaturen er lavere." en "It runs slower until the temperature drops."),
    UNEXPECTED_LOCATION(4, "Uventet plassering" en "Unexpected location", "Antennen står et annet sted enn abonnementet tilsier. Oppdater adressen i Starlink-appen." en "The dish is not where the subscription says it should be. Update the address in the Starlink app."),
    MAST(5, "Festet står ikke i lodd" en "Mount is not level", "Rett opp festet, så finner antennen satellittene lettere." en "Straighten the mount so the dish finds satellites more easily."),
    SLOW_ETHERNET(6, "Treg kabel" en "Slow cable", "Sjekk pluggene og kabelen mellom antennen og ruteren." en "Check the plugs and the cable between the dish and the router."),
    INSTALL_PENDING(8, "Oppdatering venter" en "Update pending", "Den installeres av seg selv, som regel om natta." en "It installs by itself, usually at night.", false),
    HEATING(9, "Snøsmelting er på" en "Snow melt is on", "Antennen bruker mer strøm så lenge den varmer." en "The dish uses more power while it is heating.", false),
    PSU_HOT(10, "Strømforsyningen er varm" en "Power supply is hot", "Sørg for luft rundt strømforsyningen." en "Make sure there is air around the power supply."),
    POWER_SAVE(11, "Strømsparing" en "Power saving", "Antennen hviler etter planen du har satt." en "The dish is resting on the schedule you set.", false),
    LOW_MOTOR_CURRENT(16, "Motoren får lite strøm" en "Motor current is low", "Sjekk kabelen og strømforsyningen." en "Check the cable and the power supply."),
    LOW_SIGNAL(17, "Svakere signal enn ventet" en "Weaker signal than expected", "Se etter snø, vann eller noe som står i veien." en "Look for snow, water or anything in the way."),
    SLOW_ETHERNET_100(18, "Kabelen går bare i 100 Mbit/s" en "Cable runs at only 100 Mbit/s", "Sjekk pluggene og kabelen. Farten kan ikke bli høyere slik det er nå." en "Check the plugs and the cable. The speed cannot go higher as it is now."),
    MAP_RESET(19, "Hindringskartet er nullstilt" en "Obstruction map was reset", "Antennen måler sikten på nytt. Det tar noen timer." en "The dish is measuring its view again. This takes a few hours.", false),
    WATER_DISH(20, "Vann i antennen" en "Water in the dish", "Se etter skader og vann i kontakten. Kontakt Starlink hvis varselet blir stående." en "Look for damage and water in the connector. Contact Starlink if the alert stays on."),
    WATER_ROUTER(21, "Vann i ruteren" en "Water in the router", "Koble fra strømmen, og la ruteren tørke." en "Unplug the power and let the router dry."),
    PSU_PORT_SLOW(22, "Treg port mot ruteren" en "Slow port to the router", "Prøv en annen kabel mellom strømforsyningen og ruteren." en "Try another cable between the power supply and the router."),
    NO_ETHERNET(23, "Ingen kabelforbindelse" en "No cable connection", "Sjekk at kabelen sitter i begge ender." en "Check that the cable is plugged in at both ends.");

    val title get() = names.text
    val advice get() = help.text
    /** Hendelsen når varselet er borte. */
    val over get() = "Over: ${names.no.mid()}" en "Cleared: ${names.en.mid()}"
}

data class DishStatus(
    val hardware: String = "",
    val software: String = "",
    val bootCount: Int? = null,
    val bootReason: Words? = null,
    val uptimeS: Long? = null,
    val pingMs: Float? = null,
    val lossPct: Float = 0f,
    val downMbps: Float = 0f,
    val upMbps: Float = 0f,
    val outage: DishReason? = null,
    val obstructedPct: Float = 0f,
    val obstructedNow: Boolean = false,
    /** Hvor lenge antennen har målt sikten. */
    val obstructionValidS: Float = 0f,
    val alerts: List<DishAlert> = emptyList(),
    val blocked: Words? = null,
    val ethernetMbps: Int? = null,
    val gpsOk: Boolean? = null,
    val gpsSats: Int? = null,
    val signalOk: Boolean? = null,
    val signalLow: Boolean = false,
    val azimuth: Float? = null,
    val elevation: Float? = null,
    val wantAzimuth: Float? = null,
    val wantElevation: Float? = null,
)

data class DishOutage(val startMs: Long, val durationMs: Long, val reason: DishReason) {
    val endMs get() = startMs + durationMs
}

/** Historikken er en ringbuffer: sekund nummer i ligger på plass i modulo lengden. */
class DishHistory(
    val counter: Long,
    val downBps: FloatArray,
    val upBps: FloatArray,
    val watts: FloatArray,
    val outages: List<DishOutage>,
) {
    val avgWatts: Float?
        get() = watts.filter { it > 0.5f && it < 1000f }.let { if (it.isEmpty()) null else it.average().toFloat() }

    /** Byte ned og opp for sekundene etter [since]. Er telleren nullstilt, regnes bare det som er nytt siden start. */
    fun bytesSince(since: Long): Pair<Long, Long> {
        val from = if (since > counter) 0 else since
        fun sum(a: FloatArray): Long {
            if (a.isEmpty()) return 0
            var bits = 0.0
            for (i in maxOf(from, counter - a.size) until counter) {
                val v = a[(i % a.size).toInt()]
                if (v >= 0f && v < 1e10f) bits += v
            }
            return (bits / 8).toLong()
        }
        return sum(downBps) to sum(upBps)
    }
}

/** [cells]: -1 = ikke målt, ellers 0..1 der 1 er fri sikt. [northUp] er false når kartet følger antennen selv. */
class ObstructionMap(val rows: Int, val cols: Int, val cells: FloatArray, val northUp: Boolean)

/** Hvor mye antennen bør justeres. Positiv [turn] = med klokka sett ovenfra, positiv [tilt] = høyere mot himmelen. */
data class Alignment(val turn: Float, val tilt: Float, /** Det virkelige avviket på himmelen i grader. */ val off: Float) {
    /** Peker antennen høyt, flytter en stor dreining strålen bare litt. Derfor teller avviket på himmelen, ikke dreiningen alene. */
    val good get() = off <= 5f
}

fun DishStatus.alignment(): Alignment? {
    val a = azimuth ?: return null
    val e = elevation ?: return null
    val wa = wantAzimuth ?: return null
    val we = wantElevation ?: return null
    var d = (wa - a) % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    val p = skyVector(a, e)
    val q = skyVector(wa, we)
    val off = acos((p.x * q.x + p.y * q.y + p.z * q.z).coerceIn(-1f, 1f)) * 180 / PI.toFloat()
    return Alignment(d, we - e, off)
}

/**
 * Tolker svarene fra antennen. Feltnumrene er kontrollert mot Linjevakt (MIT), se NOTICE.md.
 * Serienummer og posisjon leses bevisst ikke.
 */
object DishParser {
    private const val GPS_EPOCH = 315_964_800L
    private const val LEAP = 18L
    val UPDATE = "programvareoppdatering" en "software update"

    private val bootReasons = mapOf(
        2L to ("strømmen ble slått av og på" en "the power was cycled"), 3L to ("omstart bestilt fra appen eller Starlink" en "restart requested from the app or by Starlink"), 4L to UPDATE,
        5L to ("nye innstillinger" en "new settings"), 6L to ("antennen startet seg selv på nytt etter en feil" en "the dish restarted itself after a fault"), 9L to ("programvaren krasjet" en "the software crashed"),
        13L to ("programvaren hang seg" en "the software froze"), 14L to ("antennen startet seg selv på nytt etter en feil" en "the dish restarted itself after a fault"), 15L to ("antennen hang seg" en "the dish froze"),
    )
    private val blocks = mapOf(
        2L to ("ikke noe aktivt abonnement" en "no active subscription"), 3L to ("for langt fra adressen i abonnementet" en "too far from the subscription address"), 4L to ("til havs uten riktig abonnement" en "at sea without the right subscription"),
        6L to ("landet er sperret" en "the country is blocked"), 7L to ("datakvoten er brukt opp" en "the data allowance is used up"), 8L to ("området er stengt" en "the area is closed"), 10L to ("roaming er begrenset" en "roaming is restricted"),
        11L to ("antennen vet ikke hvor den er" en "the dish does not know where it is"), 12L to ("kontoen er stengt" en "the account is closed"), 13L to ("programvaren er for gammel" en "the software is too old"),
        14L to ("beveger seg for fort for abonnementet" en "moving too fast for the subscription"), 16L to ("området er sperret" en "the area is blocked"), 17L to ("utenfor hjemområdet" en "outside the home area"),
    )

    private fun clean(b: ByteArray) =
        b.map { (it.toInt() and 0xff).toChar() }.joinToString("").filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }.take(40)

    fun status(b: ByteArray): DishStatus? {
        val body = Pb.read(b)?.firstOrNull { it.nr == 2004 && it.wire == 2 } ?: return null
        val fields = Pb.read(body.bytes) ?: return null
        var s = DishStatus()
        for (f in fields) when (f.nr) {
            1 -> for (i in Pb.fields(f.msg)) when (i.nr) {
                2 -> s = s.copy(hardware = clean(i.msg))
                3 -> s = s.copy(software = clean(i.msg))
                8 -> s = s.copy(bootCount = i.int(1_000_000))
                1001 -> Pb.fields(i.msg).firstOrNull { it.nr == 2 }?.let { r -> s = s.copy(bootReason = bootReasons[r.raw]) }
            }
            2 -> Pb.fields(f.msg).firstOrNull { it.nr == 1 && it.wire == 0 }?.let { s = s.copy(uptimeS = it.raw) }
            1003 -> s = s.copy(lossPct = (f.num(0f, 1f) ?: 0f) * 100)
            1004 -> for (o in Pb.fields(f.msg)) when (o.nr) {
                1 -> s = s.copy(obstructedPct = (o.num(0f, 1f) ?: 0f) * 100)
                4 -> s = s.copy(obstructionValidS = o.num(0f, 1e9f) ?: 0f)
                5 -> s = s.copy(obstructedNow = o.bool)
            }
            1005 -> s = s.copy(alerts = Pb.fields(f.msg).filter { it.bool }
                .mapNotNull { a -> DishAlert.entries.firstOrNull { it.nr == a.nr } }.distinct())
            1007 -> s = s.copy(downMbps = (f.num(0f, 1e10f) ?: 0f) / 1e6f)
            1008 -> s = s.copy(upMbps = (f.num(0f, 1e10f) ?: 0f) / 1e6f)
            1009 -> s = s.copy(pingMs = f.num(0.1f, 10_000f))
            1011 -> if (s.azimuth == null) s = s.copy(azimuth = f.num(-360f, 360f))
            1012 -> if (s.elevation == null) s = s.copy(elevation = f.num(0f, 90f))
            1014 -> s = s.copy(outage = DishReason.of(Pb.fields(f.msg).firstOrNull { it.nr == 1 && it.wire == 0 }?.raw ?: 0))
            1015 -> {
                val g = Pb.fields(f.msg)
                s = s.copy(gpsOk = g.any { it.nr == 1 && it.bool }, gpsSats = g.firstOrNull { it.nr == 2 }?.int(100))
            }
            1016 -> s = s.copy(ethernetMbps = f.int(100_000)?.takeIf { it > 0 })
            1018 -> s = s.copy(signalOk = f.bool)
            1022 -> s = s.copy(signalLow = f.bool)
            1024 -> s = s.copy(blocked = blocks[f.raw])
            1027 -> {
                val a = Pb.fields(f.msg)
                fun v(nr: Int, lo: Float, hi: Float) = a.firstOrNull { it.nr == nr }?.num(lo, hi)
                s = s.copy(
                    azimuth = v(4, -360f, 360f) ?: s.azimuth, elevation = v(5, 0f, 90f) ?: s.elevation,
                    wantAzimuth = v(8, -360f, 360f), wantElevation = v(9, 0f, 90f),
                )
            }
        }
        return s
    }

    /** Antennen bruker GPS-tid i nanosekunder. Tidspunkter som ikke ligger nær nå, forkastes. */
    private fun toUnixMs(ns: Long, nowMs: Long): Long? =
        listOf(ns / 1_000_000 + (GPS_EPOCH - LEAP) * 1000, ns / 1_000_000)
            .firstOrNull { it > nowMs - 2 * 86_400_000L && it <= nowMs + 120_000 }

    fun history(b: ByteArray, nowMs: Long): DishHistory? {
        val body = Pb.read(b)?.firstOrNull { it.nr == 2006 && it.wire == 2 } ?: return null
        val f = Pb.read(body.bytes) ?: return null
        val outages = f.filter { it.nr == 1009 && it.wire == 2 }.mapNotNull { o ->
            val x = Pb.fields(o.bytes)
            fun v(nr: Int) = x.firstOrNull { it.nr == nr && it.wire == 0 }?.raw ?: 0
            val start = toUnixMs(v(2), nowMs) ?: return@mapNotNull null
            val ms = v(3) / 1_000_000
            if (ms !in 1..86_400_000) null else DishOutage(start, ms, DishReason.of(v(1)))
        }
        return DishHistory(
            counter = f.firstOrNull { it.nr == 1 && it.wire == 0 }?.raw?.coerceAtLeast(0) ?: 0,
            downBps = Pb.floats(f, 1003),
            upBps = Pb.floats(f, 1004),
            watts = Pb.floats(f, 1012).takeIf { it.isNotEmpty() } ?: Pb.floats(f, 1010),
            outages = outages,
        )
    }

    fun map(b: ByteArray): ObstructionMap? {
        val body = Pb.read(b)?.firstOrNull { it.nr == 2008 && it.wire == 2 } ?: return null
        val f = Pb.read(body.bytes) ?: return null
        val rows = f.firstOrNull { it.nr == 1 }?.int(200) ?: return null
        val cols = f.firstOrNull { it.nr == 2 }?.int(200) ?: return null
        val cells = Pb.floats(f, 3)
        if (rows < 8 || cols < 8 || cells.size != rows * cols) return null
        return ObstructionMap(rows, cols, cells, f.firstOrNull { it.nr == 6 }?.raw == 1L)
    }
}

interface DishSource {
    /** Kaster IOException når antennen ikke svarer. */
    fun status(): DishStatus
    fun history(): DishHistory
    fun map(): ObstructionMap?
    fun close() = Unit
}
