# Tapprentice

Chat with Gemini on Android, and have it do things in your other apps. Show it a task once and
it can repeat it with new values. Saved tasks can run at set times, once or repeating. On an [iPhone](iosApp/README.md), where no app may tap in another, it chats and prepares things for you to finish. Excel batches are on hold. See the [design](docs/specs/2026-12-31-foundation-design.md).

For personal use, with your own Gemini API key. There is no server and no account.

## Before you use it

- **Your chats go to Google's Gemini.** They are stored on your phone, and Google is asked not to keep them.
- **It can see and control your phone** while a session is on. From chat, that starts only when you press Start on a task. The text on your screen, your requests, your speech and
  your app names go to Google's Gemini. With a free key, Google may use them to improve its products.
- **It refuses to handle payments.** It won't open or read known payment, banking and trading apps, or pages that look like a
  UPI PIN, card or checkout screen. It recognises English wording only and can miss one, so watch it near payments.
- **On public websites it works in its own browser**, inside the app, on Android and iPhone. The text of the page goes to Gemini. It is not signed in anywhere, and asks before it submits anything.
- **You can talk to it.** The microphone in chat sends one spoken message. The button beside it starts a voice session: the app goes away and a small box at the top listens.
- **It can stay at hand.** Turn on the floating button in Settings, and a tap on it in any app starts listening. It needs screen access, and hides while the phone is locked.
- **You can close off other apps** in Settings, under Apps to stay out of. It won't open, read or tap in them. The same service's website in a browser is not covered.
- **WhatsApp bans numbers for automated or bulk messaging.** A message you approve with Start is sent without asking again, so don't use it for many people.
- It comes without warranty. See [LICENSE](LICENSE).

## Build

You need Android Studio and a phone with Android 8.1 or later.

```
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :androidApp:assembleDebug
```

The APK is in `androidApp/build/outputs/apk/debug/`. Install it, add your Gemini key, turn on Tapprentice in
Accessibility settings, and ask for something.

## Test

```
./gradlew :shared:testAndroidHostTest
python3 benchmark/run.py --serial <device> --tasks actions.json
```

The second command runs real tasks on a connected phone and changes some of its settings, then puts them back.

## Layout

| Folder | Contents |
|---|---|
| `shared/` | Chat, agent, routines, plans, safety rules, Gemini client and database, for Android and iPhone |
| `androidApp/` | Screen reading and tapping, floating panel, microphone, setup screen |
| `iosApp/` | The iPhone app, a small Swift shell around `shared/` |
| `benchmark/` | Real tasks with checked results |
| `docs/specs/` | Designs |

The fonts are [Bricolage Grotesque](https://github.com/ateliertriay/bricolage) and [Figtree](https://github.com/erikdkennedy/figtree),
SIL Open Font License. Their licences are in `shared/src/commonMain/composeResources/files/licences/`.

The voice detector in `androidApp/src/main/assets/` is [Silero VAD](https://github.com/snakers4/silero-vad), MIT licence.
