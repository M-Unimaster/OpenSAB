import XCTest

@MainActor
final class InspectionUITests: XCTestCase {
    func testEnglish() {
        check(language: "en", locale: "en_US", entry: "Simulate Bluetooth inspection",
              denied: "Simulated access denied. Try another scenario.",
              missing: "Required channels missing: 1", complete: "All required channels present")
    }

    func testGerman() {
        check(language: "de", locale: "de_DE", entry: "Bluetooth-Prüfung simulieren",
              denied: "Zugriff in der Simulation verweigert. Wähle ein anderes Szenario.",
              missing: "Fehlende Pflichtkanäle: 1", complete: "Alle benötigten Kanäle vorhanden")
    }

    private func check(language: String, locale: String, entry: String,
                       denied: String, missing: String, complete: String) {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(\(language))", "-AppleLocale", locale]
        app.launch()
        let link = app.buttons["demo.inspection"]
        XCTAssertTrue(link.waitForExistence(timeout: 10))
        if !link.isHittable { app.swipeUp() }
        XCTAssertEqual(link.label, entry)
        link.tap()
        XCTAssertTrue(app.staticTexts["inspection.notice"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["inspection.select"].exists)
        app.buttons["inspection.denied"].tap()
        XCTAssertEqual(app.staticTexts["inspection.failure"].label, denied)

        for (start, result, label) in [("partial", "incomplete", missing), ("start", "complete", complete)] {
            app.buttons["inspection." + start].tap()
            let choice = app.buttons["inspection.select"]
            XCTAssertTrue(choice.waitForExistence(timeout: 3))
            let status = app.staticTexts["inspection." + result]
            XCTAssertFalse(status.exists)
            choice.tap()
            XCTAssertTrue(status.waitForExistence(timeout: 3))
            XCTAssertEqual(status.label, label)
            let disconnect = app.buttons["inspection.disconnect"]
            if !disconnect.isHittable { app.swipeUp() }
            disconnect.tap()
            XCTAssertTrue(app.buttons["inspection.start"].waitForExistence(timeout: 3))
            XCTAssertFalse(status.exists)
        }
    }
}
