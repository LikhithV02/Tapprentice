import XCTest

/// Uses the real app and real Gemini, so it needs a key in the app first: launch it once with GEMINI_KEY set.
final class TapprenticeUITests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
        app.launch()
    }

    private func text(_ part: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", part)).firstMatch
    }

    private func press(_ name: String, timeout: TimeInterval = 30) {
        let button = app.buttons[name].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: timeout), "No button \(name)")
        button.tap()
    }

    private func keep(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }

    private func ask(_ words: String) throws {
        if text("Add your Gemini API key").waitForExistence(timeout: 2) { throw XCTSkip("There is no Gemini key in the app.") }
        let box = app.textViews["Message"].exists ? app.textViews["Message"] : app.descendants(matching: .any)["Message"].firstMatch
        XCTAssertTrue(box.waitForExistence(timeout: 5))
        box.tap()
        box.typeText(words)
        press("Send")
    }

    func testSettings() {
        press("Settings")
        press("Dark")
        sleep(1)
        keep("settings-dark")
        press("Same as phone")
        sleep(1)
        keep("settings-light")
        press("Back")
        XCTAssertTrue(text("What can I do for you?").waitForExistence(timeout: 5))
    }

    func testAnswer() throws {
        try ask("What is the capital of Karnataka? One word.")
        XCTAssertTrue(text("Bengaluru").waitForExistence(timeout: 40) || text("Bangalore").exists)
        keep("answer")
    }

    func testMessage() throws {
        try ask("Text Asha in Messages that I am running late")
        XCTAssertTrue(app.buttons["Open Messages"].firstMatch.waitForExistence(timeout: 40))
        keep("message-card")
        press("Open Messages")
        // Apple's page inside the app, or the Messages app where that is not available.
        sleep(4)
        keep("messages")
    }

    func testEvent() throws {
        try ask("Add Dentist to my calendar tomorrow at 5 pm at MG Road")
        press("Open event", timeout: 40)
        XCTAssertTrue(app.navigationBars.firstMatch.waitForExistence(timeout: 10))
        sleep(1)
        keep("event")
        app.navigationBars.buttons.element(boundBy: 0).tap()
    }

    func testReminder() throws {
        try ask("Remind me to buy milk tomorrow at 9 am")
        press("Save", timeout: 40)
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for name in ["Allow Full Access", "Allow"] where springboard.buttons[name].firstMatch.waitForExistence(timeout: 4) {
            springboard.buttons[name].firstMatch.tap()
            break
        }
        XCTAssertTrue(text("Saved in Reminders").waitForExistence(timeout: 10))
        keep("reminder")
    }

    func testWhatsAppThatIsNotInstalled() throws {
        try ask("WhatsApp Asha that I am running late")
        press("Open WhatsApp", timeout: 40)
        XCTAssertTrue(text("could not open it").waitForExistence(timeout: 10))
        keep("no-whatsapp")
    }

    func testPlace() throws {
        try ask("Open Mysore Palace in Apple Maps")
        press("Open", timeout: 40)
        let maps = XCUIApplication(bundleIdentifier: "com.apple.Maps"), safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        XCTAssertTrue(maps.wait(for: .runningForeground, timeout: 10) || safari.state == .runningForeground)
        sleep(3)
        keep("place")
    }

    func testShortcut() throws {
        try ask("Run my shortcut called Log water with the text 250 ml")
        XCTAssertTrue(app.buttons["Run"].firstMatch.waitForExistence(timeout: 40))
        keep("shortcut-card")
        press("Run")
        XCTAssertTrue(XCUIApplication(bundleIdentifier: "com.apple.shortcuts").wait(for: .runningForeground, timeout: 10))
    }

    func testChatsAreKept() throws {
        try ask("Say only the word papaya")
        XCTAssertTrue(text("apaya").waitForExistence(timeout: 40))
        app.terminate()
        app.launch()
        press("Chats")
        press("Say only the word papaya", timeout: 5)
        XCTAssertTrue(text("Say only the word papaya").waitForExistence(timeout: 5))
    }

    func testOpenSettings() throws {
        try ask("open the settings app")
        press("Open", timeout: 40)
        XCTAssertTrue(XCUIApplication(bundleIdentifier: "com.apple.Preferences").wait(for: .runningForeground, timeout: 10))
        sleep(6)
        keep("settings-app")
        app.activate()
        XCTAssertTrue(text("Opened Settings").waitForExistence(timeout: 10))
        keep("settings-opened")
    }

    func testSomethingInsideSettings() throws {
        try ask("turn on dark mode in settings")
        XCTAssertTrue(text("Then tap").waitForExistence(timeout: 40))
        keep("inside-settings")
    }

    private func allow() {
        let question = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
        guard question.waitForExistence(timeout: 6) else { return }
        keep("permission")
        // The first button refuses.
        question.buttons.element(boundBy: question.buttons.count - 1).tap()
    }

    func testAlarmIsSetListedAndDeleted() throws {
        try ask("set an alarms for 7am")
        XCTAssertTrue(app.buttons["Set alarm"].firstMatch.waitForExistence(timeout: 40))
        keep("alarm-card")
        press("Set alarm")
        allow()
        XCTAssertTrue(text("The alarm is set").waitForExistence(timeout: 10))
        press("Settings")
        XCTAssertTrue(text("Your alarms").waitForExistence(timeout: 5))
        keep("alarm-list")
        let delete = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Delete the alarm'"))
        while delete.count > 0 { delete.firstMatch.tap() }
        XCTAssertFalse(text("Your alarms").exists)
    }

    /// Takes up to two minutes, because it waits for it to ring.
    func testAlarmRings() throws {
        let clock = DateFormatter()
        clock.locale = Locale(identifier: "en_US_POSIX")
        clock.dateFormat = "h:mm a"
        try ask("set an alarm for \(clock.string(from: Date().addingTimeInterval(100))) called Tea")
        press("Set alarm", timeout: 40)
        allow()
        XCTAssertTrue(text("The alarm is set").waitForExistence(timeout: 10))
        XCUIDevice.shared.press(.home)
        let ringing = XCUIApplication(bundleIdentifier: "com.apple.springboard").descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Tea'")).firstMatch
        XCTAssertTrue(ringing.waitForExistence(timeout: 130))
        keep("alarm-rings")
    }

    // MARK: Websites. The agent works in the app's own browser, and these wait for it to finish by itself.

    private func website(_ words: String, name: String, allow: Bool = false) throws {
        try ask(words)
        press("Start", timeout: 40)
        let back = app.buttons["Back to chat"].firstMatch
        let end = Date().addingTimeInterval(200)
        var shots = 0
        while !back.exists, Date() < end {
            if allow, app.buttons["Allow"].firstMatch.exists { keep("\(name)-asks"); sleep(1); app.buttons["Allow"].firstMatch.tap() }
            if shots < 1, Date().timeIntervalSince(end) > -185 { keep("\(name)-during"); shots += 1 }
            sleep(1)
        }
        keep("\(name)-end")
        XCTAssertTrue(back.exists, "It did not finish")
        back.tap()
        XCTAssertTrue(text("Done").waitForExistence(timeout: 5))
        keep("\(name)-chat")
    }

    func testWebGame() throws { try website("Go to playtictactoe.org and play one full game against the computer until it is over, and tell me who won", name: "game") }
    func testWebWeather() throws { try website("Use a website to look up the weather in Bengaluru right now and tell me the temperature", name: "weather") }
    func testWebForm() throws { try website("Fill in the practice form at https://httpbin.org/forms/post with the name Asha, a medium pizza with onion, and submit it", name: "form", allow: true) }
}
