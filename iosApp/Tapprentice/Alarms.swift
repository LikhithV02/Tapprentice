import AlarmKit
import Shared
import SwiftUI

/// Apple's alarms. They ring in Silent mode too. They belong to this app, so the Clock app does not list them.
enum Alarms {
    private static let wordsKey = "alarm_words"
    /// What each alarm is, because Apple gives back only its id and time.
    private static var words: [String: String] {
        get { UserDefaults.standard.dictionary(forKey: wordsKey) as? [String: String] ?? [:] }
        set { UserDefaults.standard.set(newValue, forKey: wordsKey) }
    }

    static func set(title: String, hour: Int, minute: Int, date: Date?, days: [Int], words text: String, done: @escaping (String?) -> Void) {
        guard #available(iOS 26, *) else { return done("Alarms need iOS 26 or later. You can set it in the Clock app.") }
        Task { @MainActor in
            do {
                guard try await AlarmManager.shared.requestAuthorization() == .authorized else {
                    #if targetEnvironment(simulator)
                    // In the iOS 27.3 simulator, Apple's alarm service is not allowed to show its own question, and takes that for a no.
                    return done("This simulator can't ask for permission to set alarms, so it can't set one. A real iPhone asks you once.")
                    #else
                    return done("Alarms are off for Tapprentice. You can allow them in the iPhone's Settings.")
                    #endif
                }
                let schedule: Alarm.Schedule
                if let date {
                    guard date > .now else { return done("That time has passed.") }
                    schedule = .fixed(date)
                } else {
                    let week: [Locale.Weekday] = [.monday, .tuesday, .wednesday, .thursday, .friday, .saturday, .sunday]
                    schedule = .relative(.init(time: .init(hour: hour, minute: minute), repeats: days.isEmpty ? .never : .weekly(days.map { week[$0 - 1] })))
                }
                let name = LocalizedStringResource(stringLiteral: title)
                let alert: AlarmPresentation.Alert
                if #available(iOS 26.1, *) {
                    alert = .init(title: name)
                } else {
                    alert = .init(title: name, stopButton: .init(text: "Stop", textColor: .white, systemImageName: "stop.circle"))
                }
                let look = AlarmAttributes<NoMetadata>(presentation: .init(alert: alert), tintColor: Color(red: 1, green: 0.78, blue: 0.24))
                let id = UUID()
                _ = try await AlarmManager.shared.schedule(id: id, configuration: .alarm(schedule: schedule, attributes: look))
                words[id.uuidString] = text
                done(nil)
            } catch {
                done("The iPhone did not set the alarm: \(error.localizedDescription)")
            }
        }
    }

    static func all() -> [IosAlarm] {
        guard #available(iOS 26, *), let now = try? AlarmManager.shared.alarms else { return [] }
        let ids = Set(now.map(\.id.uuidString))
        // One that has rung is gone.
        words = words.filter { ids.contains($0.key) }
        return words.map { IosAlarm(id: $0.key, words: $0.value) }.sorted { $0.words < $1.words }
    }

    static func delete(_ id: String) {
        guard #available(iOS 26, *), let uuid = UUID(uuidString: id) else { return }
        try? AlarmManager.shared.cancel(id: uuid)
        words[id] = nil
    }
}

@available(iOS 26, *)
private struct NoMetadata: AlarmMetadata {}
