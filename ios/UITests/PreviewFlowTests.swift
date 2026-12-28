import XCTest

@MainActor
final class PreviewFlowTests: XCTestCase {
    func testEnglish() {
        checkDemo(language: "en", locale: "en_US", mode: "Offline simulation",
                  stopped: "Simulation stopped", inactive: "Honda menu", active: "OpenSAB display",
                  start: "Start simulation", grant: "Show OpenSAB", release: "Return to Honda",
                  stop: "Stop simulation")
    }

    func testGerman() {
        checkDemo(language: "de", locale: "de_DE", mode: "Offline-Simulation",
                  stopped: "Simulation beendet", inactive: "Honda-Menü", active: "OpenSAB-Anzeige",
                  start: "Simulation starten", grant: "OpenSAB anzeigen", release: "Zurück zu Honda",
                  stop: "Simulation beenden")
    }

    private func checkDemo(language: String, locale: String, mode: String,
                           stopped: String, inactive: String, active: String,
                           start: String, grant: String, release: String, stop: String) {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(\(language))", "-AppleLocale", locale]
        if language == "de" {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryXXXL"]
        }
        app.launch()
        let badge = app.staticTexts["demo.mode"]
        XCTAssertTrue(badge.waitForExistence(timeout: 10))
        XCTAssertEqual(badge.label, mode)
        let state = app.staticTexts["demo.state"]
        XCTAssertEqual(state.label, stopped)

        func tap(_ id: String, _ label: String, expecting status: String) {
            let button = app.buttons[id]
            XCTAssertTrue(button.waitForExistence(timeout: 3))
            XCTAssertEqual(button.label, label)
            button.tap()
            XCTAssertTrue(state.wait(for: \.label, toEqual: status, timeout: 3))
        }

        tap("demo.start", start, expecting: inactive)
        tap("demo.grant", grant, expecting: active)
        tap("demo.release", release, expecting: inactive)
        tap("demo.grant", grant, expecting: active)
        tap("demo.stop", stop, expecting: stopped)
    }
}
