#if DEBUG && targetEnvironment(simulator)
import XCTest

@MainActor
final class SessionLabUITests: XCTestCase {
    func testGerman() { check(language: "de", honda: "Honda-Menü", stopped: "Simulation beendet") }
    func testEnglish() { check(language: "en", honda: "Honda menu", stopped: "Simulation stopped") }

    private func check(language: String, honda: String, stopped: String) {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(\(language))"]
        app.launch()
        func tap(_ id: String) {
            let item = app.buttons[id]
            XCTAssertTrue(item.waitForExistence(timeout: 5))
            if !item.isHittable { app.swipeUp() }
            item.tap()
        }
        let state = app.staticTexts["lab.state"]
        tap("demo.session")
        tap("lab.start")
        tap("lab.grant")
        XCTAssertTrue(state.wait(for: \.label, toEqual: "Test A", timeout: 5))
        tap("lab.next")
        XCTAssertTrue(state.wait(for: \.label, toEqual: "Test B", timeout: 5))
        tap("lab.honda")
        XCTAssertTrue(state.wait(for: \.label, toEqual: honda, timeout: 5))
        tap("lab.grant")
        XCTAssertTrue(state.wait(for: \.label, toEqual: "Test A", timeout: 5))
        tap("lab.drop")
        tap("lab.restore")
        tap("lab.grant")
        XCTAssertTrue(state.wait(for: \.label, toEqual: "Test A", timeout: 5))
        tap("lab.stop")
        XCTAssertTrue(state.wait(for: \.label, toEqual: stopped, timeout: 5))
    }
}
#endif
