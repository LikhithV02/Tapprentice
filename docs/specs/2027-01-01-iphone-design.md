# Stage 5, iPhone app: design

Date: 1 January 2027. Status: built. Checked on the simulator only: there is no iPhone to test on. See the results at the end.

## What is different on an iPhone

Apple lets no app read or tap inside other apps. So the agent, recording, routines, the floating panel and planned runs can't exist here. This is a
rule of the iPhone, not something left for later.

What an app may do is prepare something and hand it over. That is what this app does.

## What it does

The same chat, with the same history, look and Gemini key rules. When you ask for something to be done, Gemini proposes one of these on a card:

| Ask | What happens after you press the button |
|---|---|
| A WhatsApp message | WhatsApp opens with the message written. You choose the person, if no number was given, and press Send |
| A text message | Apple's own message page opens inside the app, filled in. You press Send, and the app is told whether you did |
| A mail | Mail opens with everything filled in. You press Send |
| A calendar event | Apple's own event page opens, filled in. You press Add |
| A reminder | It is saved in Reminders, once you have allowed that |
| An alarm | It is set with Apple's AlarmKit, once you have allowed that, and rings in Silent mode too. Needs iOS 26. It is not in the Clock app, so Settings in Tapprentice lists your alarms and deletes them |
| One of your Shortcuts | It runs in the Shortcuts app, with text you give it |
| To open an app | It opens, if it is one of about 30 with a public link, such as Settings, Photos, WhatsApp or YouTube. Payment apps are not among them |
| A page or a place | It opens in the browser or Maps |

The card shows every value in full, and nothing happens before you press it. Only `https` links and the listed apps are opened, so a link can't start a UPI payment.

**Shortcuts take the place of routines.** You build one in Apple's app, and tell Tapprentice its name. To run something at a set time, use an
automation in the Shortcuts app.

On public websites it can do the work itself, in its [own browser](2027-01-02-browser-design.md).

## How it is built

| Part | Role |
|---|---|
| `shared/offer/Offer` | The eight offers: what Gemini may ask for, how the card reads, and the link each one opens. Plain Kotlin, tested |
| `shared/chat/ChatController` | Is given either an agent that controls the phone (Android) or offers (iPhone), and tells Gemini only about that |
| `shared/iosMain/IosApp` | The screens: chat and settings |
| `iosApp/` | A small Swift app around it: Keychain, opening links, Apple's event page, Reminders |

The key is kept in the Keychain, for this device only. Everything else is in the same database as on Android. Unlike on Android, a backup of the iPhone includes the chats.

## Getting it onto an iPhone

There is no App Store release. Each person opens `iosApp/Tapprentice.xcodeproj` in Xcode, picks their own Apple ID under Signing, and presses Run. With
a free Apple ID the app stops after 7 days and has to be installed again.

## Done when

Chat with real Gemini works on the simulator, each offer opens the right thing with the right content as far as the simulator has the app, all
shared tests pass on the simulator, and the Android app is unchanged.

## Not in this version

Talking to it (the iPhone keyboard has dictation), asking it from Siri or Shortcuts, finding a contact's number, and anything inside other apps.

## Results

1 January 2027, iPhone 17 simulator with iOS 27.3, with real Gemini.

| Check | Result |
|---|---|
| All 208 shared tests, run on the simulator | Pass. They found one text pattern that worked on Android only, now fixed |
| A question and its answer, and chats still there after a restart | Pass |
| Text message | Apple's page opened with the words in it. Nothing was sent |
| Calendar event, "tomorrow at 5 pm at MG Road" | Right day, time and place on Apple's page |
| Reminder, "tomorrow at 9 am" | Saved, after the permission question |
| Shortcut and place | The Shortcuts and Maps apps opened |
| WhatsApp without the app | It says that it could not open it |
| Build for a real iPhone | Succeeds, unsigned |

An alarm was set, listed, deleted and heard ringing on a simulator where the permission had been put in by hand. The iOS 27.3 simulator can't ask for it:
Apple's alarm service is refused when it tries to show the question. The two alarm tests fail there for that reason.

Opening Settings works. `App-prefs:` is not documented by Apple, so it may stop working in a later iOS.

Not checked: anything on a real iPhone, including the permission question for alarms, WhatsApp with the app installed, sending a mail, and a shortcut that exists.

The UI tests are in `iosApp/TapprenticeUITests`. They ask real Gemini, so they need a key in the app: launch it once from Xcode with `GEMINI_KEY`
set in the scheme. This works in debug builds only.
