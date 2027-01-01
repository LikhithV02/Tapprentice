# Tapprentice foundation: design

Date: 31 December 2026. Status: built. The benchmark scored 15 of 17 on a Motorola Edge 40 Neo.

## What Tapprentice is

A chat app that can also operate the phone it runs on. People chat with Gemini in sessions, as in ChatGPT or
Claude, and can ask it to carry out tasks in other apps.

It is open source and for personal use. There is no server, account or billing. Each person uses their own
Gemini API key, and the app talks to Gemini directly. It is not published on Google Play or the App Store.

| Platform | How it is installed | What it can do |
|---|---|---|
| Android 8.1 or later, 64-bit ARM | Signed APK from GitHub Releases | Everything |
| iPhone | Built or sideloaded by each person as a signed IPA. iPhones can't install APK or AAB files | Chat first. Controlling other apps is a later experiment |

## Stages

Each stage gets its own spec.

1. **Foundation** (this document): chat, the agent, stronger guardrails
2. **[Record and repeat](2026-12-31-record-and-repeat-design.md)**: show the agent a task once, and have it repeat the task with different content
3. **Batches from Excel**: a file of names, numbers and instructions becomes a reviewed list of tasks
4. **Scheduling**: run a task at a set time
5. **[iPhone app](2027-01-01-iphone-design.md)**

## Project structure

```
shared/                  Kotlin Multiplatform, used by Android and iPhone
  commonMain/com/tapprentice/
    agent/               The observe, plan, act, verify loop, commands and safety rules
    gemini/              Gemini client, step picking, speech to text
    ui/theme/            Colours, light and dark
    chat/                Conversations, task cards, chat screens
    data/                On-device database
  commonTest/            Tests for all of the above
androidApp/              Android only
  control/               Accessibility service, floating panel, session
  voice/                 Microphone and finding where speech starts and ends
  settings/              API key and corrected names
  src/debug/             Benchmark entry points, never in a release
iosApp/                  Empty until stage 5
benchmark/               Runs real tasks on a phone and checks the result
```

`shared` never depends on `androidApp`. `agent` sees the phone only through `ScreenPort`, the model through
`BrainPort` and the person through `UserPort`, so each can be replaced or faked in tests.

### Taken from Anvit

The source is branch `feature/screen-agent-gemini` at `e3f6377`. Copied: the agent core, the Gemini client, the
accessibility service, the panel and their tests.

Left behind: Gemma, document search, the model downloader and the 287 MB offline speech model. Voice therefore
needs internet. A 0.6 MB detector still runs on the phone, so silence is never uploaded.

## Parts of this stage

### 1. Chat (built)

- A list of sessions, and a conversation screen with streaming replies. Text only in this stage.
- Sessions, messages and task results are stored in a database on the phone, and can be deleted.
- For each message Gemini either replies or calls one tool, `run_phone_task(goal)`. The goal is shown in the chat
  with **Start** and **Cancel**, and nothing on the phone is touched before Start.
- Start opens the floating panel. The panel shows each step and always has **Stop**.
- When the task ends, its steps and result are added to the same conversation, so the next message can refer to them.
- Requests are sent with `store: false`, so the app keeps Gemini's own reply steps, with their signatures, and sends
  them back on each turn. A long chat sends only about its last 60 messages.
- Sending another message without pressing Start counts as Cancel. A stopped reply keeps the words written so far.
- Without screen access, chat still works and the task card explains how to turn it on.
- Text read from other apps is data. It never starts a task, and it cannot change the goal.

### 2. Stronger guardrails (built)

These rules are Kotlin code. The model cannot relax them.

| Situation | Rule |
|---|---|
| Payment, banking or trading app in front | Blocked. The screen is not sent to Gemini, and the agent does not open the app |
| UPI PIN, card or checkout screen inside any app | Same. This covers Amazon Pay inside Amazon and payments inside WhatsApp |
| Password, PIN or OTP field | Never filled in. Its content is never sent |
| Send, delete, call, post, install, sign out | Needs a tap on **Allow**. A spoken "yes" does not count |
| Screen that can't be read | The agent stops and hands over |

Gaps in the copied code that this closed:

- `SafetyPolicy.PAYMENT_APPS` is a short list, backed by names containing "bank", "wallet" or ".upi". Banking apps
  whose package name has none of these are missed.
- The policy looks at which app is in front, not at what the screen is for, so payment pages inside other apps are missed.
- `SafetyPolicy` allows `OpenApp` and `OpenSettings` without checking which app is being opened.

- After the model or the person had decided, the screen was not checked again, so a payment page that appeared
  meanwhile could be touched.
- Long screens were cut short before anything looked at them, so payment wording further down was missed.
- A code typed into a field the app did not mark as a password was sent to Gemini.

`PaymentGuard` holds the list of payment apps, the signs of a payment page and the controls that pay. A page is
judged by several signs together, so a chat that only mentions "UPI" is not blocked. Pay buttons and ways into a
payment area, such as "Amazon Pay" or "Send money", are never pressed. "Place order" asks, because it can be cash
on delivery.

Limits: page detection reads English only, and was written from typical wording rather than captured from real apps.
It cannot see pages an app hides from accessibility services, but those can't be operated either.

### 3. API key storage (built)

The key is encrypted with AES-256, using a key held in the Android Keystore. If the phone can't do that, the key is not
saved at all. It is never logged, exported or included in the APK.

### 4. Saved task format (built)

Every task finished from chat is stored as a list of steps: the action, the control's role, label and id, the app, and the text
typed. Steps that failed or did nothing are left out, and so are screen positions. Stage 2 replays and adapts these steps, and stage 3 fills in their text per row.

## Privacy

While a session is on, Gemini receives the request, the text on the screen, app names and speech. The setup screen
says so, and says that Google may use data sent with a free key to improve its products.

## Limits to state in the README

- WhatsApp does not allow automated or bulk messaging and can ban numbers for it. Tapprentice drafts messages, and the
  person approves each one. It will not add ways to avoid detection.
- Android's Advanced Protection mode blocks apps like this one.
- Some screens hide their content from accessibility services, and the agent cannot see them.
- The software comes without warranty, under the MIT licence.

## Errors

| Failure | What happens |
|---|---|
| No internet, or Gemini is down | One retry, then a plain message. The conversation is kept |
| Key rejected or limit reached | A message saying which, with a way to change the key |
| Android turns off screen access during a task | The task ends and the chat says why |
| Incoming call | The agent stops |
| App closed during a task | The task is marked interrupted. It never resumes by itself |

## Done when

- All tests in `shared` pass, on Android and for iPhone.
- New tests cover payment apps, payment pages inside other apps, opening a blocked app, and ordinary screens that
  mention payments and must not be blocked.
- `benchmark/run.py --tasks actions.json` passes at least 15 of 17 tasks on a real phone, which is Anvit's result.
- A person can install the APK, add a key, chat, run a task from chat and see its result there.
