import XCTest

/// Går gjennom appen slik en bruker gjør, mot den falske antennen på Mac-en. Bildene legges i SHOTS.
final class AppTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() { continueAfterFailure = false }
    override func tearDown() { XCUIDevice.shared.orientation = .portrait }

    private var pad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    private func start(_ args: String...) {
        app.launchArguments = args
        app.launch()
    }

    private func find(_ text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@ OR value CONTAINS %@", text, text)).firstMatch
    }

    private func see(_ text: String, _ seconds: TimeInterval = 30, line: UInt = #line) {
        if find(text).waitForExistence(timeout: seconds) { return }
        shot("feil-linje\(line)")
        XCTFail("Fant ikke «\(text)»\n\(app.debugDescription.prefix(6000))", line: line)
    }

    /// Trykker midt på elementet. Compose sier ikke alltid fra at det kan trykkes på.
    private func press(_ e: XCUIElement) { e.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }

    private func tap(_ text: String, line: UInt = #line) {
        see(text, 15, line: line)
        press(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", text)).firstMatch)
    }

    /// Bytter side. Samme ord kan stå på et kort, så det er plassen i menyen som avgjør. På telefon ligger Innstillinger øverst.
    private func open(_ name: String, line: UInt = #line) {
        for _ in 0..<15 {
            for e in app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", name)).allElementsBoundByIndex where e.exists {
                let f = e.frame, w = app.frame
                if pad ? f.maxX < 125 : f.minY > w.height - 130 || f.maxY < 130 && f.minX > w.width - 120 { return press(e) }
            }
            sleep(1)
        }
        shot("feil-linje\(line)")
        XCTFail("Fant ikke siden «\(name)»\n\(app.debugDescription.prefix(6000))", line: line)
    }

    /// Ruller til elementet står fritt mellom tittelen og menyen eller tastaturet. Drar i margen, så ingen felt eller grafer tar imot.
    private func reach(_ text: String, line: UInt = #line) {
        for _ in 0..<16 {
            let e = find(text), keys = app.keyboards.firstMatch
            let bottom = keys.exists ? keys.frame.minY - 60 : app.frame.height - (pad ? 40 : 130)
            let above = e.exists && e.frame.minY < 130
            if e.exists, !above, e.frame.maxY < bottom {
                // Et trykk mens siden ruller stopper bare rullingen. Vent til den har stått stille en stund.
                var y = CGFloat.nan, still = 0
                for _ in 0..<20 where still < 3 { usleep(500_000); let now = e.frame.minY; still = now == y ? still + 1 : 0; y = now }
                return
            }
            func at(_ y: CGFloat) -> XCUICoordinate { app.coordinate(withNormalizedOffset: CGVector(dx: 0.985, dy: y)) }
            above ? at(0.3).press(forDuration: 0.05, thenDragTo: at(0.5)) : at(0.55).press(forDuration: 0.05, thenDragTo: at(0.25))
        }
        shot("feil-linje\(line)")
        XCTFail("Kom ikke fram til «\(text)»", line: line)
    }

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["SHOTS"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    func testAntenneOgMaaling() {
        start("-lang", "no")
        see("Linja er", 60)
        sleep(20)
        shot("ekte-naa")
        open("Antenne")
        see("Sikt mot himmelen")
        reach("fake_dish")
        shot("ekte-antenne")
        app.terminate()
        app.launch()
        see("Linja er", 60)
    }

    func testVaeret() {
        start("-lang", "no")
        see("Linja er", 60)
        reach("Bruk omtrentlig posisjon")
        shot("vaer-spor")
        tap("Bruk omtrentlig posisjon")
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow While Using App"]
        if allow.waitForExistence(timeout: 15) { shot("vaer-tillatelse"); allow.tap() }
        see("Varsel fra Meteorologisk institutt", 60)
        reach("Varsel fra Meteorologisk institutt")
        shot("vaer")
    }

    func testLoggOgRapport() {
        start("-lang", "no")
        see("Linja er", 60)
        open("Logg")
        see("Ny logg")
        let field = app.textFields.firstMatch.exists ? app.textFields.firstMatch : find("Navn på logg og rapport")
        field.tap()
        app.typeText("Fiberprøve")
        reach("Start logging")
        tap("Start logging")
        see("Logger siden")
        XCTAssertFalse(app.keyboards.firstMatch.exists, "Tastaturet ligger over knappene")
        shot("logg-gaar")
        // Kortet med fartstesten vokser når testen er ferdig, og knappene under flytter seg. Trykk først når det står stille.
        _ = app.descendants(matching: .any).matching(NSPredicate(format: "label MATCHES %@ OR label CONTAINS %@", "Målt [0-9].*", "Testen ble ikke fullført")).firstMatch.waitForExistence(timeout: 90)
        reach("Lagre på enheten")
        tap("Lagre på enheten")
        for _ in 0..<3 where !find("linjerapport-fiberprove").waitForExistence(timeout: 20) {
            // Apples vindu viser av og til ikke filnavnet. Da lagres rapporten, og den må ligge i mappa når vinduet åpnes igjen.
            // Kommer vinduet ikke i det hele tatt, gikk ikke trykket inn.
            shot("lagre-uten-navn")
            if find("Save").exists { tap("Save"); sleep(3) } else { print("MERK: trykket på Lagre åpnet ikke vinduet") }
            tap("Lagre på enheten")
        }
        see("linjerapport-fiberprove")
        shot("lagre")
        app.terminate()
        app.launch() // loggen skal gå videre etter omstart
        open("Logg")
        see("Fiberprøve")
        reach("Avslutt loggen")
        tap("Avslutt loggen")
        tap("Avslutt")
        reach("Ferdig logg: Fiberprøve")
        shot("logg-ferdig")
        open("Nå")
        reach("Test farten")
        tap("Test farten")
        let done = app.descendants(matching: .any).matching(NSPredicate(format: "label MATCHES %@", "Målt [0-9].*")).firstMatch
        if !done.waitForExistence(timeout: 60) {
            // Fartstjeneren svarer ikke alltid. Da må appen si fra, og neste forsøk må gå.
            shot("fartstest-avbrutt")
            see("Testen ble ikke fullført")
            tap("Test farten")
            if !done.waitForExistence(timeout: 90) { shot("feil-fartstest"); XCTFail("Fartstesten ga ikke noe svar") }
        }
        reach("Test farten")
        shot("fartstest")
    }

    func testAlleSkjermerPaaBeggeSpraak() {
        // Tekster som synes uten å rulle, også på telefon.
        let content = [
            "Nå": "Himmelen over antennen", "Brudd": "Hvor feilen lå", "Antenne": "Sikt mot himmelen", "Statistikk": "Oppsummert", "Logg": "Logger siden", "Innstillinger": "Språk / Language",
            "Now": "The sky above the dish", "Outages": "Where the fault was", "Dish": "View of the sky", "Stats": "Summary", "Log": "Logging since", "Settings": "Språk / Language",
        ]
        for (lang, look, names) in [("no", "NIGHT", ["Nå", "Brudd", "Antenne", "Statistikk", "Logg", "Innstillinger"]), ("en", "DAY", ["Now", "Outages", "Dish", "Stats", "Log", "Settings"])] {
            start("-lang", lang, "-look", look, "-demo", "1")
            see(lang == "no" ? "Linja er" : "The line is", 60)
            var last = ""
            for side in pad ? [UIDeviceOrientation.portrait, .landscapeLeft] : [.portrait] {
                if pad { XCUIDevice.shared.orientation = side; sleep(3) }
                for n in names {
                    open(n)
                    // Hver side må ha innhold, ikke bare overskrift og meny. Tallene for tre døgn på Logg regnes ut først.
                    // Et trykk går av og til ikke inn i simulatoren. Da står forrige side der fortsatt. En tom side skal stoppe testen.
                    if !find(content[n]!).waitForExistence(timeout: 60), last != n, !last.isEmpty, find(content[last]!).exists { open(n) }
                    see(content[n]!, 60)
                    last = n
                    sleep(3)
                    shot("\(lang)-\(n.replacingOccurrences(of: "å", with: "aa"))\(side == .portrait ? "" : "-liggende")")
                }
            }
            app.terminate()
        }
    }

    /// Bildene til App Store, med demotall. Kjøres bare av workflowen «Butikkbilder».
    func testButikkbilder() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["STORE"] != nil, "Bare for butikken")
        let pages = [
            ("no", "nb_NO", [("Nå", "Himmelen over antennen"), ("Antenne", "Sikt mot himmelen"), ("Brudd", "Hvor feilen lå"), ("Statistikk", "Oppsummert"), ("Logg", "Logger siden")]),
            ("en", "en_US", [("Now", "The sky above the dish"), ("Dish", "View of the sky"), ("Outages", "Where the fault was"), ("Stats", "Summary"), ("Log", "Logging since")]),
        ]
        for (lang, region, names) in pages {
            start("-lang", lang, "-look", "NIGHT", "-demo", "1", "-AppleLocale", region)
            see(lang == "no" ? "Linja er" : "The line is", 60)
            if pad { XCUIDevice.shared.orientation = .landscapeLeft; sleep(3) }
            sleep(45) // grafen over ping akkurat nå må få noe å vise
            for (i, (n, text)) in names.enumerated() {
                open(n)
                see(text, 60)
                sleep(4)
                shot("\(lang)-\(i + 1)")
            }
            app.terminate()
        }
    }
}
