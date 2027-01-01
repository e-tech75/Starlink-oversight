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
            if e.exists, !above, e.frame.maxY < bottom { sleep(1); return } // rullingen må stå stille før trykket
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

    /// Bytter side mange ganger fra kald start, og noterer hver gang innholdet mangler.
    private func bytt(_ id: String) {
        var feil = 0
        let want = [("Nå", "Veien ut"), ("Brudd", "Hvor feilen lå"), ("Antenne", "Sikt mot himmelen"), ("Statistikk", "Siste døgn"), ("Logg", "Lagre på enheten"), ("Innstillinger", "Utseende")]
        for r in 0..<4 {
            start("-lang", "no", "-look", "NIGHT", "-demo", "1")
            see("Linja er", 60)
            if r % 2 == 0 { sleep(3) }
            for (i, (n, t)) in (want + want).enumerated() {
                open(n)
                let t0 = Date()
                let ok = find(t).waitForExistence(timeout: n == "Logg" ? 40 : 12)
                print("BYTT \(id) \(r) \(n) \(ok ? "ok" : "TOM") \(String(format: "%.1f", Date().timeIntervalSince(t0)))")
                if !ok {
                    feil += 1
                    shot("tom-\(id)-\(r)-\(i)")
                    for l in app.debugDescription.split(separator: "\n").prefix(70) { print("TRE \(id)\(r)\(i) \(l.prefix(200))") }
                }
            }
        }
        XCTAssertEqual(feil, 0, "Tomme sider")
    }
    func testByttA() { bytt("A") }
    func testByttB() { bytt("B") }
    func testByttC() { bytt("C") }
    func testByttD() { bytt("D") }
    func testByttE() { bytt("E") }
    func testByttF() { bytt("F") }
    func testByttG() { bytt("G") }
    func testByttH() { bytt("H") }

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
        reach("Lagre på enheten")
        tap("Lagre på enheten")
        if !find("linjerapport-fiberprove").waitForExistence(timeout: 20) {
            // Apples vindu viser av og til ikke filnavnet. Da lagres rapporten, og den må ligge i mappa når vinduet åpnes igjen.
            shot("lagre-uten-navn")
            tap("Save")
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
        if !done.waitForExistence(timeout: 90) { shot("feil-fartstest"); XCTFail("Fartstesten ga ikke noe svar") }
        reach("Test farten")
        shot("fartstest")
    }

    func testAlleSkjermerPaaBeggeSpraak() {
        for (lang, look, names) in [("no", "NIGHT", ["Nå", "Brudd", "Antenne", "Statistikk", "Logg", "Innstillinger"]), ("en", "DAY", ["Now", "Outages", "Dish", "Stats", "Log", "Settings"])] {
            start("-lang", lang, "-look", look, "-demo", "1")
            see(lang == "no" ? "Linja er" : "The line is", 60)
            for side in pad ? [UIDeviceOrientation.portrait, .landscapeLeft] : [.portrait] {
                if pad { XCUIDevice.shared.orientation = side; sleep(3) }
                for n in names {
                    open(n)
                    if n == "Logg" || n == "Log" { see(lang == "no" ? "Lagre på enheten" : "Save to device", 60) } // tallene for tre døgn regnes ut først
                    sleep(3)
                    shot("\(lang)-\(n.replacingOccurrences(of: "å", with: "aa"))\(side == .portrait ? "" : "-liggende")")
                }
            }
            app.terminate()
        }
    }
}
