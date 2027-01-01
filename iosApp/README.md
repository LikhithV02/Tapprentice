# iPhone app

The same chat as on Android. Apple lets no app tap inside other apps, so instead of doing things for you it prepares them: a WhatsApp
message, a text, a mail, a calendar event, a reminder, one of your Shortcuts, or a link. You finish them. See the
[design](../docs/specs/2027-01-01-iphone-design.md).

It has only been tried on the simulator.

## Build and run

You need a Mac with Xcode 16 or later and Android Studio, whose Java builds the shared code.

1. Open `iosApp/Tapprentice.xcodeproj` in Xcode. The first build takes several minutes.
2. Choose a simulator and press Run. If Xcode has none, get one under Settings, Components.
3. For a real iPhone, pick your Apple ID under Signing & Capabilities, and change the bundle identifier to one of your own.
   With a free Apple ID the app stops after 7 days, and you run it again from Xcode.

Then add your Gemini API key in the app's Settings.

## Layout

| File | Role |
|---|---|
| `Tapprentice/TapprenticeApp.swift` | Shows the screens, which are in `shared/src/iosMain` and `shared/src/commonMain` |
| `Tapprentice/Phone.swift` | Keychain, opening links, Apple's event page, Reminders |
