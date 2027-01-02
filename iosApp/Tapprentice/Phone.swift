import EventKit
import EventKitUI
import MessageUI
import Security
import Shared
import UIKit

/// What the shared code asks of an iPhone.
final class Phone: NSObject, IosPhone {
    static let shared = Phone()

    private let events = EKEventStore()
    private var eventDone: ((KotlinBoolean) -> Void)?
    private var messageDone: ((KotlinBoolean?) -> Void)?

    // MARK: Key

    private let item: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "gemini_key", kSecAttrAccount: "user"]

    func readKey() -> String? {
        var found: CFTypeRef?
        let query = item.merging([kSecReturnData: true]) { $1 }
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess, let data = found as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func saveKey(key: String) -> Bool {
        forgetKey()
        // Never in a backup, and never on another device.
        let new = item.merging([kSecValueData: Data(key.utf8), kSecAttrAccessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]) { $1 }
        return SecItemAdd(new as CFDictionary, nil) == errSecSuccess
    }

    func forgetKey() {
        SecItemDelete(item as CFDictionary)
    }

    // MARK: Other apps

    func open(link: String, done: @escaping (KotlinBoolean) -> Void) {
        guard let url = URL(string: link) else { return done(KotlinBoolean(bool: false)) }
        // Without the app, a WhatsApp link would open a web page, and the message would be nowhere.
        let onlyInApp = url.host == "wa.me"
        UIApplication.shared.open(url, options: onlyInApp ? [.universalLinksOnly: true] : [:]) { opened in DispatchQueue.main.async { done(KotlinBoolean(bool: opened)) } }
    }

    func writeMessage(number: String?, text: String, done: @escaping (KotlinBoolean?) -> Void) {
        guard MFMessageComposeViewController.canSendText(), let top = Self.topController() else { return done(nil) }
        let page = MFMessageComposeViewController()
        page.recipients = number.map { [$0] }
        page.body = text
        page.messageComposeDelegate = self
        messageDone = done
        top.present(page, animated: true)
    }

    /// Apple's own page needs no access to the calendar, because the user adds the event there.
    func addEvent(title: String, start: String, end: String?, place: String?, done: @escaping (KotlinBoolean) -> Void) {
        guard let from = Self.time(start), let top = Self.topController() else { return done(KotlinBoolean(bool: false)) }
        let event = EKEvent(eventStore: events)
        event.title = title
        event.startDate = from
        event.endDate = end.flatMap(Self.time).flatMap { $0 > from ? $0 : nil } ?? from.addingTimeInterval(3600)
        event.location = place
        let page = EKEventEditViewController()
        page.eventStore = events
        page.event = event
        page.editViewDelegate = self
        page.presentationController?.delegate = self
        eventDone = done
        top.present(page, animated: true)
    }

    func addReminder(title: String, due: String?, done: @escaping (String?) -> Void) {
        let save: (Bool) -> Void = { [events] allowed in
            DispatchQueue.main.async {
                guard allowed else { return done("Reminders is off for Tapprentice. You can allow it in the iPhone's Settings.") }
                guard let list = events.defaultCalendarForNewReminders() else { return done("There is no list in Reminders to save it in.") }
                let reminder = EKReminder(eventStore: events)
                reminder.title = title
                reminder.calendar = list
                if let date = due.flatMap(Self.time) {
                    reminder.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: date)
                    reminder.addAlarm(EKAlarm(absoluteDate: date))
                }
                do {
                    try events.save(reminder, commit: true)
                    done(nil)
                } catch {
                    done("Reminders did not save it: \(error.localizedDescription)")
                }
            }
        }
        if #available(iOS 17, *) {
            events.requestFullAccessToReminders { allowed, _ in save(allowed) }
        } else {
            events.requestAccess(to: .reminder) { allowed, _ in save(allowed) }
        }
    }

    func setAlarm(title: String, hour: Int32, minute: Int32, date: String?, days: [KotlinInt], words: String, done: @escaping (String?) -> Void) {
        let clock = String(format: "%02d:%02d", hour, minute)
        Alarms.set(title: title, hour: Int(hour), minute: Int(minute), date: date.flatMap { Self.time("\($0)T\(clock)") }, days: days.map(\.intValue), words: words, done: done)
    }

    func alarms() -> [IosAlarm] { Alarms.all() }

    func deleteAlarm(id: String) { Alarms.delete(id) }

    // MARK: Look

    private var look = UIUserInterfaceStyle.unspecified

    func show(look: Int32) {
        self.look = [.unspecified, .light, .dark][Int(look)]
        // At the start there is no window yet.
        DispatchQueue.main.async { Self.windows().forEach { $0.overrideUserInterfaceStyle = self.look } }
    }

    var uses24Hours: Bool {
        DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: .current)?.contains("a") == false
    }

    // MARK: Helpers

    /// A time on this iPhone's own clock, like 2027-01-31T18:30.
    private static func time(_ text: String) -> Date? {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        for pattern in ["yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd'T'HH:mm:ss"] {
            format.dateFormat = pattern
            if let date = format.date(from: text) { return date }
        }
        return nil
    }

    private static func windows() -> [UIWindow] {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows)
    }

    private static func topController() -> UIViewController? {
        var top = windows().first(where: \.isKeyWindow)?.rootViewController
        while let next = top?.presentedViewController { top = next }
        return top
    }

    private func finishEvent(_ added: Bool) {
        eventDone?(KotlinBoolean(bool: added))
        eventDone = nil
    }
}

extension Phone: EKEventEditViewDelegate, UIAdaptivePresentationControllerDelegate {
    func eventEditViewController(_ page: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) {
        page.dismiss(animated: true) { self.finishEvent(action == .saved) }
    }

    /// Swiped away.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        finishEvent(false)
    }
}

extension Phone: MFMessageComposeViewControllerDelegate {
    func messageComposeViewController(_ page: MFMessageComposeViewController, didFinishWith result: MessageComposeResult) {
        page.dismiss(animated: true) {
            self.messageDone?(KotlinBoolean(bool: result == .sent))
            self.messageDone = nil
        }
    }
}
