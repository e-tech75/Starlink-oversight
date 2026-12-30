import XCTest

/// Går gjennom appen slik en bruker gjør, mot den falske antennen på Mac-en. Bildene legges i SHOTS.
final class AppTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() { continueAfterFailure = false }

    private func start(_ args: String...) {
        app.launchArguments = args
        app.launch()
    }

    private func find(_ text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func see(_ text: String, _ seconds: TimeInterval = 30, line: UInt = #line) {
        if find(text).waitForExistence(timeout: seconds) { return }
        shot("feil-linje\(line)")
        XCTFail("Fant ikke «\(text)»\n\(app.debugDescription.prefix(6000))", line: line)
    }

    private func tap(_ text: String, line: UInt = #line) {
        see(text, 15, line: line)
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", text)).firstMatch.tap()
    }

    /// Ruller til elementet er over menyen nederst.
    private func reach(_ text: String, line: UInt = #line) {
        for _ in 0..<8 {
            let e = find(text)
            if e.exists, e.frame.maxY < app.frame.height - 130, e.frame.minY > 60 { return }
            app.swipeUp(velocity: .slow)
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
        tap("Antenne")
        see("Sikt mot himmelen")
        reach("fake_dish")
        shot("ekte-antenne")
        app.terminate()
        app.launch()
        see("Linja er", 60)
    }

    func testLoggOgRapport() {
        start("-lang", "no")
        see("Linja er", 60)
        tap("Logg")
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
        see("linjerapport-fiberprove")
        shot("lagre")
        app.terminate()
        app.launch() // loggen skal gå videre etter omstart
        tap("Logg")
        see("Fiberprøve")
        reach("Avslutt loggen")
        tap("Avslutt loggen")
        tap("Avslutt")
        reach("Ferdig logg: Fiberprøve")
        shot("logg-ferdig")
        tap("Nå")
        reach("Test farten")
        tap("Test farten")
        see("Målt", 60)
        reach("Test farten")
        shot("fartstest")
    }

    func testAlleSkjermerPaaBeggeSpraak() {
        for (lang, look, names) in [("no", "NIGHT", ["Nå", "Brudd", "Antenne", "Statistikk", "Logg", "Innstillinger"]), ("en", "DAY", ["Now", "Outages", "Dish", "Stats", "Log", "Settings"])] {
            start("-lang", lang, "-look", look, "-demo", "1")
            see(lang == "no" ? "Linja er" : "The line is", 60)
            for n in names {
                tap(n)
                sleep(3)
                shot("\(lang)-\(n.replacingOccurrences(of: "å", with: "aa"))")
            }
            app.terminate()
        }
    }
}
