# Trial: the agent on an iPhone, driven from a Mac

Date: 1 January 2027. This is a trial, not a feature. It answers one question: can the same agent work inside other apps on an iPhone?

**Yes, on the simulator.** Not tried on a real iPhone.

## How

Apple's UI test runner may read and tap in any app. The trial runs Tapprentice's own agent inside it. The agent loop, the safety rules and the Gemini
client are the ones Android uses. Only the eyes and hands are new: `AgentTrial.kt` and `AgentTrial.swift`, about 300 lines.

## Results

iPhone 17e simulator, iOS 27.3, real Gemini. Checked in the simulator's own settings and databases, not by what the agent said.

| Task | Worked | Time |
|---|---|---|
| Turn on dark mode in Settings | 3 of 3 | 7 to 8 s |
| Add an event tomorrow at 5 pm | 3 of 3, after the time wheel was added | 15 to 28 s |
| Create a reminder | 3 of 3 | 10 to 12 s |

- Two more rounds are not counted. They used names that were already there, and the agent rightly did nothing.
- The first tries at the event failed on the iPhone's time wheel, which Android does not have.
- It left Apple's permission questions alone, and stopped to ask before discarding a draft. Nobody was there, so it ended.

## What it does not show

- Apps from the App Store, such as WhatsApp. The simulator has none.
- A real iPhone: Developer Mode, signing, the cable or Wi-Fi link, and how the 7-day limit of a free Apple ID feels.
- Recording a task by showing it. The test runner can't see a person's touches.

## To run it

Run `testPrepare` once, then the others. `KEY_FILE` names a file with a line such as `GEMINI_API_KEY=…`.

```
cd iosApp
TEST_RUNNER_KEY_FILE=/path/to/.env TEST_RUNNER_WHAT="Haircut" xcodebuild test -project Tapprentice.xcodeproj -scheme Tapprentice \
  -destination 'platform=iOS Simulator,name=iPhone 17e' -only-testing:TapprenticeUITests/AgentTrial/testEvent
```
