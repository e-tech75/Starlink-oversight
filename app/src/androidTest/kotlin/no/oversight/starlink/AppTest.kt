package no.oversight.starlink

import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import no.oversight.starlink.core.en
import no.oversight.starlink.core.LineKind
import no.oversight.starlink.core.Rough
import no.oversight.starlink.core.Weather

/** Kjøres mot den falske antennen. .github/scripts/emulator.sh kutter nettet når logglinja «KUTT» kommer. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppTest {
    companion object {
        /** Emulatoren står på engelsk. Testene leser norsk, unntatt den som prøver språkvalget. */
        @BeforeClass @JvmStatic fun norsk() { Settings(InstrumentationRegistry.getInstrumentation().targetContext).english = false }
    }

    /** Så en feil i språktesten ikke velter de andre. */
    @After fun ryddOpp() {
        monitor.settings.english = false
        monitor.settings.alwaysOn = false
        monitor.settings.place = null
        monitor.settings.weather = null
        if (monitor.settings.testStart == 0L && monitor.settings.logs.isEmpty()) return
        MonitorService.set(ins.targetContext, false)
        until("fartstesten før tømming") { monitor.live.value.speedPhase == null }
        monitor.settings.testStart = 0
        monitor.clearAll()
        until("tømming") { monitor.settings.logs.isEmpty() && monitor.db.speeds(0, Long.MAX_VALUE).isEmpty() }
    }

    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val dev = UiDevice.getInstance(ins)
    private val monitor get() = rule.activity.monitor

    private fun shot(name: String) {
        rule.waitForIdle() // testklokka tegner bare når den blir bedt om det
        Thread.sleep(1500)
        rule.waitForIdle()
        Thread.sleep(300)
        dev.takeScreenshot(File(rule.activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "$name.png"))
    }

    private fun open(tab: String) { rule.onAllNodes(hasText(tab) and isSelectable()).onFirst().performClick() }
    private fun signal(s: String) = android.util.Log.i("OversightTest", s)
    private fun until(what: String, seconds: Int = 60, f: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!f()) {
            assertTrue("Ventet for lenge på: $what. ${monitor.live.value.copy(map = null, pings = monitor.live.value.pings.takeLast(4))}", System.currentTimeMillis() < end)
            Thread.sleep(300)
        }
    }

    @Test fun a_ekteMaalingOgBrudd() {
        until("antennen") { monitor.live.value.let { it.dishFresh && it.map != null && it.mode == Mode.OK } }
        val d = monitor.live.value.dish!!
        assertEquals("fake_dish", d.hardware)
        assertEquals(42f, d.downMbps, 0.1f)
        until("nok målinger") { monitor.live.value.pings.count { it.second != null } >= 8 }
        rule.onNodeWithText("Måler: Starlink").assertExists()
        shot("ekte-naa")
        open("Antenne"); shot("ekte-antenne")
        open("Nå")
        signal("KUTT")
        until("bruddet") { monitor.live.value.mode == Mode.DOWN }
        rule.waitUntilAtLeastOneExists(hasText("Linja er nede"), 10_000)
        shot("ekte-brudd")
        Thread.sleep(5000)
        signal("GJENOPPRETT")
        until("at linja kommer tilbake") { monitor.live.value.mode == Mode.OK }
        until("lagret brudd") { monitor.db.outages(0, Long.MAX_VALUE).isNotEmpty() }
        val o = monitor.db.outages(0, Long.MAX_VALUE).first()
        assertEquals("OBSTRUCTED", o.cause.name)
        assertTrue("Varighet ${o.durationMs}", o.durationMs in 5_000..60_000)
        assertTrue(monitor.live.value.watts == 52f)
    }

    @Test fun b_demoOgAlleSkjermer() {
        rule.runOnUiThread { monitor.setDemo(true) }
        until("demo") { monitor.live.value.let { it.demo && it.pings.size > 6 } }
        open("Nå")
        rule.waitUntilAtLeastOneExists(hasText("oppetid\nsiste døgn", substring = true), 10_000)
        val under = rule.onNodeWithText("oppetid\nsiste døgn", substring = true).fetchSemanticsNode().size.width / rule.activity.resources.displayMetrics.density
        assertTrue("Teksten går inn i målebuen: $under dp", under <= 150)
        if (rule.activity.resources.configuration.screenWidthDp >= 1200) {
            fun left(t: String) = rule.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.left
            assertEquals("Ping skal ligge under været", left("Været"), left("Ping akkurat nå"), 1f)
            // Hele Nå skal være synlig uten å rulle.
            for (t in listOf("Måler: Starlink", "Veien ut", "Trafikk gjennom antennen", "Hindret, mest mot nordvest", "Fartstest", "Test farten", "Siste døgn", "Målt", "Oppdiktet varsel", "Ping akkurat nå")) {
                val n = rule.onNodeWithText(t).assertIsDisplayed().fetchSemanticsNode()
                assertTrue("$t er kuttet: ${n.boundsInRoot} ${n.size}", n.boundsInRoot.height >= n.size.height - 2 && n.boundsInRoot.width >= n.size.width - 2)
            }
            val bottom = rule.activity.window.decorView.height - ViewCompat.getRootWindowInsets(rule.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            for (t in listOf("Trafikk gjennom antennen", "Målt")) assertTrue("$t ligger bak knappene", rule.onNodeWithText(t).fetchSemanticsNode().boundsInWindow.bottom <= bottom)
            assertTrue("Kuppelen er for liten", rule.onNode(hasContentDescription("Himmelen over antennen", substring = true)).fetchSemanticsNode().size.height / rule.activity.resources.displayMetrics.density > 150)
            assertEquals("Trafikk skal ligge under veien ut", left("Veien ut"), left("Trafikk gjennom antennen"), 1f)
        }
        for (t in listOf("Nå", "Brudd", "Antenne", "Statistikk", "Logg")) { open(t); shot("demo-$t".replace("å", "aa")) }
        rule.waitUntilAtLeastOneExists(hasText("Lagre på enheten"), 10_000)
        rule.runOnUiThread { monitor.setDemo(false) }
        until("ekte modus") { !monitor.live.value.demo }
        assertTrue("Demotall havnet i ekte database", monitor.db.speeds(0, Long.MAX_VALUE).isEmpty())
    }

    @Test fun d_infoMedVersjonOgOppdatering() {
        rule.onAllNodes(hasContentDescription("Info", substring = true)).onFirst().performClick()
        rule.onNodeWithText("© 2026 e-tech75").assertIsDisplayed()
        rule.onNodeWithText(BuildConfig.VERSION_NAME).assertIsDisplayed()
        if (Updater.state.value !is Update.Available) {
            until("stille sjekk") { Updater.state.value !is Update.Checking }
            rule.onNodeWithText("Se etter oppdatering").performClick()
            until("svar fra GitHub") { Updater.state.value.let { it is Update.Latest || it is Update.Available || it is Update.Failed } }
        }
        android.util.Log.i("OversightTest", "Oppdatering: ${Updater.state.value}")
        shot("info")
    }

    @Test fun e_innstillingerOgUtseende() {
        rule.runOnUiThread { monitor.setDemo(true) }
        openSettings("Innstillinger")
        shot("innstillinger")
        rule.onNodeWithText("Lys").performScrollTo().performClick()
        shot("lys-innstillinger")
        open("Nå")
        until("demo") { monitor.live.value.let { it.demo && it.pings.size > 6 } }
        shot("lys-naa")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Himmelen over antennen"))
        rule.waitUntilAtLeastOneExists(hasText("Hindret, mest mot nordvest"), 10_000)
        shot("lys-kuppel")
        rule.activityRule.scenario.recreate()
        shot("lys-omstart")
        assertEquals(Look.DAY, monitor.settings.look)
        rule.runOnUiThread { monitor.settings.look = Look.NIGHT; monitor.setDemo(false) }
    }

    private fun openSettings(name: String) {
        // På telefon er innstillingene et tannhjul, på nettbrett et punkt i menyen.
        val gear = rule.onAllNodes(hasContentDescription(name))
        if (gear.fetchSemanticsNodes().isNotEmpty()) gear.onFirst().performClick() else open(name)
    }

    private fun texts() = rule.onAllNodes(SemanticsMatcher("alt") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    @Test fun g_engelsk() {
        rule.runOnUiThread { monitor.setDemo(true) }
        until("demo") { monitor.live.value.let { it.demo && it.pings.size > 6 } }
        openSettings("Innstillinger")
        rule.onNodeWithText("EN  English").performClick()
        rule.waitUntilAtLeastOneExists(hasText("Measure 24/7"), 5_000)
        assertTrue("Valget ble ikke lagret", Settings(ins.targetContext).english)
        shot("en-settings")
        val seen = LinkedHashSet<String>(texts())
        for (t in listOf("Now", "Outages", "Dish", "Stats", "Log")) {
            open(t); shot("en-$t")
            repeat(6) { seen += texts(); rule.onAllNodes(hasScrollToIndexAction()).onFirst().performTouchInput { swipeUp() }; rule.waitForIdle() }
            seen += texts()
        }
        assertTrue("Leste for lite: ${seen.size}", seen.size > 100)
        val words = Regex("[æøåÆØÅ]|\\b(og|ikke|er|av|på|til|Ingen|Siste|Brudd|Antenne|Ruter|Linja|Oppetid|Pakketap|Fart|Ned|Opp|Trykk|Dra|dager|antennen|Del)\\b")
        assertEquals(emptyList<String>(), seen.filter { it != "Språk / Language" && words.containsMatchIn(it) })
        openSettings("Settings")
        rule.onNodeWithText("NO  Norsk").performScrollTo().performClick()
        rule.waitUntilAtLeastOneExists(hasText("Mål hele døgnet"), 5_000)
        rule.runOnUiThread { monitor.setDemo(false) }
    }

    @Test fun g_himmelkuppelen() {
        rule.runOnUiThread { monitor.setDemo(true) }
        open("Nå")
        until("kartet") { monitor.live.value.let { it.demo && it.map != null } }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Himmelen over antennen"))
        rule.onNode(hasContentDescription("Himmelen over antennen", substring = true)).assertIsDisplayed()
        shot("kuppel")
        rule.onNode(hasContentDescription("Forklar kuppelen")).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Dra for å snu", substring = true), 5_000); shot("kuppel-hjelp")
        rule.onNodeWithText("Lukk").performClick()
        rule.waitUntilDoesNotExist(hasText("Dra for å snu", substring = true), 5_000)
        open("Antenne")
        rule.waitUntilAtLeastOneExists(hasContentDescription("Himmelen over antennen", substring = true), 10_000)
        shot("kuppel-antenne")
        if (rule.activity.resources.configuration.screenWidthDp >= 1200) for (n in listOf(hasContentDescription("Himmelen over antennen", substring = true), hasContentDescription("Kart over sikten fra antennen"), hasText("Mest hindret mot nordvest", substring = true), hasText("Ikke kartlagt"), hasText("Avvik på himmelen"), hasText("Om antennen"), hasText("GB per dag", substring = true))) {
            val f = rule.onNode(n).assertIsDisplayed().fetchSemanticsNode()
            assertTrue("Kuttet: ${f.boundsInRoot} ${f.size}", f.boundsInRoot.height >= f.size.height - 2)
            assertTrue("For liten: ${f.size}", f.size.height > 20)
        }
        rule.runOnUiThread { monitor.setDemo(false) }
    }

    @Test fun h_loggMedNavnOgRapport() {
        until("antennen") { monitor.live.value.let { it.dishFresh && it.mode == Mode.OK } }
        open("Logg"); shot("logg-ny")
        rule.onNodeWithText("Navn på logg og rapport").performTextInput("Fiberprøve")
        Thread.sleep(1500); shot("logg-navn")
        rule.onNodeWithText("Fiber").performScrollTo().performClick()
        until("valget fiber") { monitor.settings.line == LineKind.FIBER }
        rule.onNodeWithText("Start logging").performScrollTo().performClick()
        until("at loggen starter") { monitor.settings.testStart > 0 }
        rule.waitUntilAtLeastOneExists(hasText("Valg for loggen"), 10_000)
        // Fartstesten skal synes der loggen startes: mens den går, eller med svaret når emulatoren er treg.
        signal("Fartstest vises: ${monitor.live.value.speedPhase} ${monitor.live.value.speedError}")
        rule.waitUntilAtLeastOneExists(hasText("Laster ned") or hasText("Laster opp") or hasText("Ned") or hasText("sist målt", substring = true) or hasText("Testen ble ikke fullført", substring = true), 20_000)
        rule.onNodeWithText("Tester: Fiber").assertExists()
        shot("logg-gaar")
        rule.onNodeWithText("Valg for loggen").performScrollTo(); shot("logg-valg")
        val start = monitor.settings.testStart
        rule.onNodeWithText("7 døgn").performSemanticsAction(SemanticsActions.OnClick)
        until("7 døgn") { monitor.settings.testHours == 168 }
        rule.onNodeWithText("3 døgn").performSemanticsAction(SemanticsActions.OnClick)
        until("3 døgn") { monitor.settings.testHours == 72 }
        assertEquals("Loggen skal gå videre når varigheten endres", start, monitor.settings.testStart)
        val ime = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime())
        assertEquals("Tastaturet ligger over knappene", false, ime)
        // På liggende nettbrett skal hele loggen få plass på ett bilde, og bli stående også mens det skrives.
        if (rule.activity.resources.configuration.screenWidthDp >= 1000) {
            for (t in listOf("Tester: Fiber", "Fart ned", "Brudd på linja", "Pakketap", "Sikt hindret", "Film i 4K", "Ping siden start (ms)", "Lagre på enheten", "Brudd til Excel", "Avslutt loggen")) {
                rule.onNodeWithText(t).assertIsDisplayed()
                val n = rule.onNodeWithText(t).fetchSemanticsNode()
                assertTrue("$t er kuttet: ${n.boundsInRoot} ${n.size}", n.boundsInRoot.height >= n.size.height - 2 && n.boundsInRoot.width >= n.size.width - 2)
            }
            val by = hasSetTextAction() and hasText("Utarbeidet av")
            // Appen lukker tastaturet rett etter start, så et tidlig trykk kan bli overkjørt. Da trykkes det en gang til.
            fun typing() = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            for (i in 1..3) { if (typing()) break; rule.onNode(by).performClick(); val end = System.currentTimeMillis() + 5000; while (!typing() && System.currentTimeMillis() < end) { rule.waitForIdle(); Thread.sleep(200) }; signal("Tastatur etter trykk $i: ${typing()}") }
            rule.onNode(by).performTextInput("Prøve")
            until("navnet på den som lager rapporten") { monitor.settings.by == "Prøve" }
            Thread.sleep(2500); shot("logg-skriv")
            rule.onNode(by).assertIsFocused()
            val seen = rule.onNode(by).fetchSemanticsNode()
            val insets = ViewCompat.getRootWindowInsets(rule.activity.window.decorView)!!
            assertTrue("Tastaturet kom ikke, så testen sier ingenting", insets.isVisible(WindowInsetsCompat.Type.ime()))
            assertTrue("Feltet ligger bak tastaturet: ${seen.boundsInRoot} ${seen.size}", seen.boundsInRoot.height >= seen.size.height - 2 &&
                seen.boundsInWindow.bottom <= rule.activity.window.decorView.height - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            rule.runOnUiThread { rule.activity.window.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.ime()) } }
            Thread.sleep(1500); shot("logg-samlet")
        }
        // Menyen på telefon flyter over nederste kant, så knappen trykkes direkte og ikke på et punkt på skjermen.
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Lagre på enheten"))
        rule.onAllNodes(hasText("Lagre på enheten")).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        val ok = dev.wait(Until.findObject(By.res("android:id/button1")), 15_000)
        assertTrue("Mappevelgeren kom ikke", ok != null)
        ok.click()
        fun sh(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).bufferedReader().readText()
        // Mappevelgeren lager en tom fil først, og appen fyller den etterpå.
        var txt = ""
        until("at rapporten er lagret", 20) {
            txt = sh("find /sdcard/Download -name linjerapport-fiberprove*.txt").lines().firstOrNull { it.isNotBlank() }?.let { sh("cat $it") }.orEmpty()
            txt.isNotEmpty()
        }
        assertTrue(txt, txt.startsWith("LINJERAPPORT: Fiberprøve"))
        val notes = ins.targetContext.getSystemService(android.app.NotificationManager::class.java)
        until("linja i døgnvarselet") { notes.activeNotifications.any { it.notification.extras.getCharSequence("android.text")?.startsWith("Måler Starlink. Ping") == true } }
        until("fartstesten") { monitor.live.value.speedPhase == null }
        signal("Fartstest: ${monitor.db.speeds(0, Long.MAX_VALUE).firstOrNull()} ${monitor.live.value.speedError}")
        // Merket øverst sier at loggen går, og åpner den.
        open("Nå"); shot("logg-merke")
        rule.onNode(hasText("Logger", substring = true) and hasClickAction()).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Tester: Fiber"), 10_000)
        rule.onNode(hasText("Logger", substring = true) and hasClickAction()).assertDoesNotExist()
        rule.runOnUiThread { monitor.stopLog() }
        val log = monitor.settings.logs.single()
        assertEquals("Fiberprøve", log.name)
        assertEquals(LineKind.FIBER, log.kind)
        assertTrue("Sikten fulgte ikke med: $log", log.obstructedPct != null && log.dish.startsWith("fake_dish"))
        rule.waitUntilAtLeastOneExists(hasText("Ny logg"), 10_000)
        shot("logg-ferdig")
    }

    @Test fun f_nettSomIkkeKanBrukesStopperIkkeAppen() {
        val gone = android.net.Network.fromNetworkHandle(65_000L shl 32 or 0xcafed00dL)
        assertEquals(null, Probe.connect(gone, "1.1.1.1", 443))
        assertEquals(null, Probe.gateway(gone, "192.168.1.1"))
        assertEquals(false, Probe.allowed(gone))
    }

    @Test fun f_alleKortHarPlassPaaNaa() {
        for (gone in listOf(emptySet(), setOf(Spot.SKY), setOf(Spot.WEATHER), setOf(Spot.SKY, Spot.WEATHER), setOf(Spot.ALWAYS))) {
            val has = Spot.entries.toSet() - gone
            assertEquals("Uten $gone", has.sorted(), Spot.lanes(has).flatten().sorted())
            assertEquals("Ett bilde uten $gone", has.sorted(), Spot.board(has).flatten().sorted())
        }
    }

    @Test fun h_hendelser() {
        fun e(t: Long, w: no.oversight.starlink.core.Words) = Event(t, w, "" en "")
        val wait = no.oversight.starlink.core.DishAlert.INSTALL_PENDING
        val log = listOf(e(6, wait.names), e(5, wait.over), e(4, "Antennen startet på nytt" en "Dish restarted"), e(3, wait.names), e(2, wait.names), e(1, wait.names))
        assertEquals(listOf(6L, 5L, 4L, 1L), log.withoutRepeats().map { it.t })
        assertEquals(listOf(true, false, true), listOf(4L, 5L, 7L).map { log.waiting(wait, it) })
        assertFalse(emptyList<Event>().waiting(wait, 9))
    }

    @Test fun i_vaeret() {
        // En database fra før været kom med, skal beholde målingene.
        val c = ins.targetContext
        c.deleteDatabase("gammel.db")
        c.openOrCreateDatabase("gammel.db", 0, null).use { db ->
            db.execSQL("CREATE TABLE minute(t INTEGER PRIMARY KEY, covered INTEGER, sent INTEGER, lost INTEGER, ping REAL, pmax REAL, jitter REAL, gw REAL, down REAL, up REAL)")
            db.execSQL("CREATE TABLE speed(id INTEGER PRIMARY KEY AUTOINCREMENT, t INTEGER, down REAL, up REAL, ping REAL)")
            db.execSQL("INSERT INTO minute VALUES(60000,60000,20,0,9,12,1,2,NULL,NULL)")
            db.execSQL("INSERT INTO speed(t,down,up,ping) VALUES(60000,126,72,9)")
            db.version = 1
        }
        Sql(c, "gammel.db").use { sql ->
            val db = Db(sql)
            assertEquals(9f, db.minutes(0, 100_000).single().ping)
            assertEquals(126f, db.speeds(0, 100_000).single().down)
            db.add(Weather(0, 0.4f, 1.1f, 6f, "sleet"))
            assertEquals(Rough.SLEET, db.weather(1000, 100_000).single().rough)
        }
        c.deleteDatabase("gammel.db")
        // Fra 0.2.70 mangler bare stikkprøvene.
        assertEquals(listOf("CREATE TABLE probe(t INTEGER PRIMARY KEY)"), upgrade(2))
        assertEquals(emptyList<String>(), upgrade(DB_VERSION))

        val svar = """{"properties":{"timeseries":[
            {"time":"2026-12-31T12:00:00Z","data":{"instant":{"details":{"air_temperature":0.3,"wind_speed":5.2}},"next_1_hours":{"summary":{"symbol_code":"sleet"},"details":{"precipitation_amount":1.4}}}},
            {"time":"2027-01-03T12:00:00Z","data":{"instant":{"details":{"air_temperature":-2.0}},"next_6_hours":{"summary":{"symbol_code":"snow"},"details":{}}}}]}}"""
        assertEquals(listOf(Weather(1_798_718_400_000, 0.3f, 1.4f, 5.2f, "sleet")), Met.parse(svar))
        assertEquals("59.91,-10.75", roundPlace(59.9139, -10.7522))

        assertEquals(null, monitor.settings.weather)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Bruk omtrentlig posisjon"))
        shot("vaer-spor")
        ins.uiAutomation.grantRuntimePermission(c.packageName, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        rule.onNodeWithText("Bruk omtrentlig posisjon").performSemanticsAction(SemanticsActions.OnClick)
        until("posisjonen", 90) { monitor.live.value.let { !it.weatherBusy && (monitor.settings.place != null || it.weatherError != null) } }
        signal("Posisjon: ${monitor.settings.place} ${monitor.live.value.weatherError}")
        if (monitor.settings.place == null) {
            // Emulatoren har ikke alltid en posisjon. Varselet skal prøves likevel.
            monitor.settings.place = "59.91,10.75"; monitor.settings.weather = true
        }
        fun hours() = System.currentTimeMillis().let { monitor.db.weather(it, it + 86_400_000) }
        until("varselet eller en feilmelding", 90) { hours().isNotEmpty() || monitor.live.value.weatherError != null }
        signal("Varsel: ${hours().size} timer, ${hours().firstOrNull()} ${monitor.live.value.weatherError}")
        if (hours().isNotEmpty()) {
            rule.waitUntilAtLeastOneExists(hasScrollToNodeAction(), 5_000)
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Varsel fra Meteorologisk institutt"))
        }
        shot("vaer")
        rule.runOnUiThread { monitor.weather(false, true) }
        assertEquals("Posisjonen skal slettes når været slås av", null, monitor.settings.place)
        until("at kortet forsvinner") { rule.onAllNodes(hasText("Varsel fra Meteorologisk institutt")).fetchSemanticsNodes().isEmpty() }
        rule.runOnUiThread { monitor.setDemo(true) }
        until("demo") { monitor.live.value.let { it.demo && it.pings.size > 3 } }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Oppdiktet varsel"))
        rule.onNode(hasText("Kan gi lavere fart", substring = true)).assertExists()
        shot("vaer-demo")
        rule.runOnUiThread { monitor.setDemo(false) }
    }

    @Test fun c_tjenestenMaalerUtenSkjerm() {
        rule.runOnUiThread { MonitorService.set(rule.activity, true) }
        until("antennen") { monitor.live.value.dishFresh }
        dev.pressHome()
        val n = monitor.live.value.pings.lastOrNull()?.first ?: 0
        Thread.sleep(9000)
        assertTrue("Målingen stoppet da appen ble lagt bort", (monitor.live.value.pings.lastOrNull()?.first ?: 0) > n + 5000)
        ins.targetContext.let { MonitorService.set(it, false) }
    }
}
