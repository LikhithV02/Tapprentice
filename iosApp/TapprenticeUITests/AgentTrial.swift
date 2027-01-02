import Shared
import XCTest

/// A trial: Tapprentice's own agent, working inside Apple's apps on a simulator. Nothing here is scripted. Gemini picks each step.
/// It reads the Gemini key from the file named in KEY_FILE, and is skipped without one.
@MainActor
final class AgentTrial: XCTestCase {
    /// A new name for every try, because the agent rightly does nothing when it is already there.
    private static let what = ProcessInfo.processInfo.environment["WHAT"] ?? "Dentist"

    func testDarkMode() async throws { try await run("Turn on dark mode in Settings") }
    func testEvent() async throws { try await run("Add an event called \(Self.what) to my calendar tomorrow at 5 pm") }
    func testReminder() async throws { try await run("Create a reminder called \(Self.what) in the Reminders app") }

    /// Run this first. It stands in for the person: it opens each app once and refuses what Apple asks on first use. The agent never does.
    func testPrepare() {
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        func refuse() {
            while springboard.alerts.firstMatch.waitForExistence(timeout: 2) {
                let question = springboard.alerts.firstMatch
                let no = question.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Don'")).firstMatch
                (no.exists ? no : question.buttons.firstMatch).tap()
            }
        }
        refuse()
        for id in ["com.apple.mobilecal", "com.apple.reminders"] {
            let app = XCUIApplication(bundleIdentifier: id)
            app.launch()
            refuse()
            let go = app.buttons["Continue"].firstMatch
            if go.waitForExistence(timeout: 3) { go.tap() }
            refuse()
        }
    }

    private func run(_ goal: String) async throws {
        guard let path = ProcessInfo.processInfo.environment["KEY_FILE"], let file = try? String(contentsOfFile: path, encoding: .utf8),
              let line = file.split(separator: "\n").first(where: { $0.uppercased().contains("GEMINI") }), let value = line.split(separator: "=", maxSplits: 1).last
        else { throw XCTSkip("There is no Gemini key. Name its file in KEY_FILE.") }
        let key = value.trimmingCharacters(in: CharacterSet(charactersIn: "\"' \r"))
        let hands = Hands()
        XCUIDevice.shared.press(.home)
        let started = Date()
        let (state, message): (String, String) = await withCheckedContinuation { answer in
            AgentTrialKt.runAgentTrial(
                goal: goal, key: key, phone: hands, names: Hands.apps.map(\.0), ids: Hands.apps.map(\.1),
                log: { text in print("TRIAL \(text)") }, done: { answer.resume(returning: ($0, $1)) }
            )
        }
        print("TRIAL END \(state) in \(Int(Date().timeIntervalSince(started))) s: \(message)")
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = "trial-\(name.split(separator: " ").last?.dropLast() ?? "")"
        shot.lifetime = .keepAlways
        add(shot)
        XCTAssertEqual(state, "DONE", message)
    }
}

private final class Hands: NSObject, TrialPhone {
    static let apps = [
        ("Settings", "com.apple.Preferences"), ("Calendar", "com.apple.mobilecal"), ("Reminders", "com.apple.reminders"), ("Maps", "com.apple.Maps"), ("Safari", "com.apple.mobilesafari"),
        ("Messages", "com.apple.MobileSMS"), ("Photos", "com.apple.mobileslideshow"), ("Contacts", "com.apple.MobileAddressBook"), ("Files", "com.apple.DocumentsApp"), ("Shortcuts", "com.apple.shortcuts"),
    ]
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    private var front = "com.apple.springboard"

    private func app(_ id: String) -> XCUIApplication { XCUIApplication(bundleIdentifier: id) }

    private func current() -> XCUIApplication {
        if front != "com.apple.springboard", app(front).state == .runningForeground { return app(front) }
        front = Self.apps.map(\.1).first { app($0).state == .runningForeground } ?? "com.apple.springboard"
        return app(front)
    }

    func look() -> TrialScreen? {
        // Apple's own questions are for a person to answer.
        let question = springboard.alerts.firstMatch
        let asked = question.exists
        let shown = asked ? springboard : current()
        guard let tree = try? (asked ? question.snapshot() : shown.snapshot()) else { return nil }
        let size = springboard.frame.size
        let id = asked ? "com.apple.springboard.alert" : front
        let name = Self.apps.first { $0.1 == id }?.0 ?? (asked ? "iPhone question" : "Home screen")
        return TrialScreen(app: id, name: name, width: Int32(size.width), height: Int32(size.height), root: copy(tree, in: CGRect(origin: .zero, size: size)))
    }

    private func copy(_ e: XCUIElementSnapshot, in screen: CGRect) -> TrialNode {
        let f = e.frame.isNull || e.frame.isInfinite ? .zero : e.frame
        // The keyboard is for typing, not for reading.
        let children = e.children.filter { $0.elementType != .keyboard }.map { copy($0, in: screen) }
        return TrialNode(
            kind: Self.kind(e.elementType), label: e.label, value: e.value.map { "\($0)" }, placeholder: e.placeholderValue, identifier: e.identifier,
            x: Int32(f.minX), y: Int32(f.minY), width: Int32(f.width), height: Int32(f.height), enabled: e.isEnabled, selected: e.isSelected, focused: e.hasFocus,
            visible: f.intersects(screen), children: children
        )
    }

    private static func kind(_ t: XCUIElement.ElementType) -> String {
        switch t {
        case .button: "button"
        case .link: "link"
        case .tab: "tab"
        case .menuItem: "menuItem"
        case .popUpButton: "popUpButton"
        case .icon: "icon"
        case .cell: "cell"
        case .switch: "switch"
        case .toggle: "toggle"
        case .slider: "slider"
        case .textField: "textField"
        case .secureTextField: "secureTextField"
        case .searchField: "searchField"
        case .textView: "textView"
        case .scrollView: "scrollView"
        case .table: "table"
        case .collectionView: "collectionView"
        case .image: "image"
        case .pickerWheel: "pickerWheel"
        case .staticText: "text"
        default: "other"
        }
    }

    private func point(_ x: Int32, _ y: Int32) -> XCUICoordinate {
        springboard.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: Double(x), dy: Double(y)))
    }

    func tap(x: Int32, y: Int32, seconds: Double) {
        if seconds > 0 { point(x, y).press(forDuration: seconds) } else { point(x, y).tap() }
    }

    func drag(x1: Int32, y1: Int32, x2: Int32, y2: Int32) { point(x1, y1).press(forDuration: 0.05, thenDragTo: point(x2, y2)) }

    func turn(x: Int32, y: Int32, to text: String) -> Bool {
        let at = CGPoint(x: Double(x), y: Double(y))
        guard let wheel = current().pickerWheels.allElementsBoundByIndex.first(where: { $0.frame.contains(at) }), let now = wheel.value as? String else { return false }
        // It reads "9 o’clock" and "00 minutes", but is set with "5" and "05".
        var wanted = text
        if let new = Int(text.prefix { $0.isNumber }) { wanted = now.contains("minute") ? String(format: "%02d", new) : String(new) }
        else if ["AM", "PM"].contains(text.uppercased()) { wanted = text.uppercased() }
        else if wanted != now { return false }
        // A value the wheel does not have would end the whole test.
        if let n = Int(wanted), !(now.contains("minute") ? 0...59 : 0...31).contains(n) { return false }
        wheel.adjust(toPickerWheelValue: wanted)
        return (wheel.value as? String)?.hasPrefix(wanted) == true
    }

    func type(text: String) { current().typeText(text) }

    func open(app id: String) -> Bool {
        let target = app(id)
        // From its first page, wherever it was left.
        target.launch()
        front = id
        return target.wait(for: .runningForeground, timeout: 10)
    }

    func home() {
        XCUIDevice.shared.press(.home)
        front = "com.apple.springboard"
    }
}
