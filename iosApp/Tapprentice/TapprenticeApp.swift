import SwiftUI
import Shared

@main
struct TapprenticeApp: App {
    init() {
        #if DEBUG
        // For trying it on a simulator without typing a key: set GEMINI_KEY when it is launched.
        if let key = ProcessInfo.processInfo.environment["GEMINI_KEY"], !key.isEmpty { _ = Phone.shared.saveKey(key: key) }
        #endif
    }

    var body: some Scene {
        WindowGroup {
            Screens().ignoresSafeArea()
        }
    }
}

/// The screens are written once, in Kotlin, for both phones.
private struct Screens: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        IosAppKt.mainViewController(phone: Phone.shared)
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
