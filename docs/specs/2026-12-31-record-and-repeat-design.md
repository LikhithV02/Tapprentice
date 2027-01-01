# Stage 2, record and repeat: design

Date: 31 December 2026. Status: approved, updated on 1 January 2027 after the tap test. Built and checked on a phone. See the results at the end. Builds on the [foundation](2026-12-31-foundation-design.md).

## What it does

You show Tapprentice a task once. It repeats the task later with different content, and copes when the app looks
a little different. A saved task is called a **routine**.

Example: you record sending "Your invoice is ready" to Rahul in WhatsApp, and mark the name and the message as parts that
change. Later you say "send Asha the invoice message, say it's ready on Friday" and press Start.

## What the tap test showed

Apps can't be relied on to say what the user tapped. Android Settings reported every tap, but an app built with Compose
reported none of 5. So the recorder catches touches itself: a clear layer over the screen takes each touch, looks up
the control under it, and passes the same touch on to the app.

On a Motorola Edge 40 Neo, in everyday use of WhatsApp, Gmail, Brave, Calendar, Settings, LocalSend (Flutter) and
Tapprentice (Compose):

| | |
|---|---|
| Taps that reached the app | 103 of 103 |
| Taps whose control was found | 90. Most of the rest were on things that are not controls, or under another window |
| Added delay | 62 ms typical, 94 ms for the slowest tenth |
| Scrolls cut short | 17 of 86. A scroll is repeated after the finger lifts, and the next touch interrupts it |

So scrolls are repeated faster than they were made, and the lookup goes by app window, not by whatever is on top. The
keyboard is never covered. Android's own back and home swipes still work.

## Recording

1. **Record a task** is in the chat menu. It explains in two lines what is recorded, then leaves the app.
2. The floating panel shows a red dot, the number of steps, **Pause** and **Finish**. The agent does nothing meanwhile. Recording also ends by itself after 10 minutes.
3. Each thing you do becomes a `SavedStep`: the action and what the control is, never where it was.

| You do | What is kept |
|---|---|
| Open an app | The app |
| Tap or long-press | The control's role, label and id |
| Type | Only the final text of the field, once you move on |
| Flip a switch | The state you left it in, so a repeat sets it on or off and never just toggles it |
| Scroll | Nothing. A repeat scrolls by itself until it finds the next control |
| Swipe sideways | The direction, if it changed the screen |
| Press Back or Home | That step |

The screen is read before each touch is passed on, so the control is still there. It is kept in memory only, and replaced
by the next one.

**When a tap hits nothing known**, and the screen changes, the step is marked as unclear. Review asks "What did you tap
here?" and lists the controls that were there. You choose one or remove the step. Recording itself is never interrupted.
Some switches in Android's Settings are hidden from apps like this one. They end up here, and a repeat can't press them.

**Never recorded:** passwords, PINs and codes. Payment, banking and trading apps, and payment pages, pause the recording
until you leave them, and the panel says so. Calls pause it too.

## Review

Nothing is saved, and nothing is sent to Gemini, until you have seen the steps.

- The steps are listed in plain words: *Open WhatsApp. Tap "Rahul". Type "Your invoice is ready" in Message. Tap Send.*
- You can delete a step and give the routine a name.
- Tap any text to mark it as **changes each time**, and name it, such as *contact* or *message*. Text you typed is suggested
  first. The recorded value stays as the example.
- A marked name is replaced everywhere it appears, so "Rahul" as the search text and "Rahul" as the result stay in step.

A finished phone task in chat gets a **Save as routine** button that opens the same review. It uses the steps stored
since stage 1.

## Running

- From the **Routines** list: fill in the parts that change, press Start.
- From chat: Gemini knows the names of your routines and of their parts, but not the recorded values or steps. It can
  propose one through a second tool, `run_routine(name, values)`. The card shows the routine and every value in full, and
  nothing happens before Start.

For each step:

1. **Find the control** on the current screen by id, role and label, with your values filled in. In a list row, such as a
   chat with its last message, only the name has to match. Two equal matches count as not found.
2. **Not there?** Wait for the screen to settle, then scroll to look for it. If the app was just opened and is somewhere deeper,
   go back up to three times. Two equal matches are never searched past.
3. **Still not there?** Gemini takes over for that one step. It gets the routine's name, the step in words and the screen,
   and at most 6 moves. Then the recorded steps carry on.
4. **Do it and check it worked**, with the same rules as any other task.

When every control is found, a run needs no Gemini calls, so it is fast and works offline.

If Gemini found a different way, the result offers **Remember this way**. A routine never changes without being asked.

## Guardrails

- Every step goes through `SafetyPolicy` on the live screen, as in stage 1. Having recorded a step does not approve it.
- **Send, delete, call and post still need Allow, every time.** The panel shows the real recipient and message.
- Payment screens end the run.
- If the step before a Send had to be worked out by Gemini, the panel says so beside Allow.
- One run at a time, for one set of values. Doing many rows is stage 3, and it keeps the approval.

## How it is built

| Part | Role |
|---|---|
| `shared/agent/StepRunner` | Taken out of `AgentLoop`: check the rules, find the control again, act, verify. Used by the agent and by routines, so there is one path to the screen |
| `shared/routine/Recorder` | Turns touches and screens into steps. Plain Kotlin |
| `shared/routine/Routine` | Name, steps, and the parts that change |
| `shared/routine/StepMatcher` | Finds the control for a step on a screen |
| `shared/routine/RoutineRunner` | Runs the steps, and hands one to `AgentLoop` when needed |
| `shared/routine/ui` | Routines list, review, values |
| `androidApp/control/TouchLayer` | Catches touches and passes them on, and shows the recording panel |

`SavedStep` gains the state a switch was left in. The database goes to version 2 with a `routines` table, and existing
chats are kept.

## When something goes wrong

| Problem | What happens |
|---|---|
| The app is not installed | Says so before starting |
| A control can't be found, by Gemini either | Stops at that step, says which, and lists what was already done |
| No internet when Gemini is needed | The same |
| The app closes while recording | The recording is lost. It is only in memory until review |
| You touch the phone during a run | The step is looked for again on the new screen. **Stop** ends the run |

A stopped run is never continued or repeated by itself, because a message may already have been sent.

## Not in this stage

Excel files, schedules, conditions and loops, games and other apps without readable controls, drawing and other free
gestures, and sharing routines.

## Tests

- **Recorder**: event sequences to steps, including unclear taps, corrected typing, secrets and payment pages.
- **Matcher**: same screen, changed layout, changed id, changed label, a longer list, two people with the same name.
- **Runner**: no model call when all is found, one step handed to Gemini and back, Allow before every send, a payment page
  halfway, stopping.
- **Database**: version 1 chats survive the upgrade.
- **On a phone**: record and repeat three routines, without sending anything to anyone: a display setting, a calendar
  event with a different title, and a note with different text. The same three again after the font size is changed.

## Done when

The three phone routines work with new values and with the larger font, at least two of them without any Gemini call, all
tests pass, and the stage 1 benchmark still scores 15 of 17.

## Decisions to confirm

1. (Changed on 1 January 2027, not built yet: see "Sending without asking twice" in the [scheduling design](2027-01-01-scheduling-design.md).) **Allow on every send**, also in routines you recorded yourself. This is slower for repeated messages, and it is what
   stops a wrong match from messaging the wrong person.
2. **Recordings stay on the phone until you save them.** Afterwards Gemini sees only routine names and part names, plus a
   step when it has to help with it.
3. **The app never changes a routine on its own.** You choose Remember this way.

## Results on a phone

1 January 2027, Motorola Edge 40 Neo.

| Routine | Normal text | Larger text (1.3) | Gemini calls |
|---|---|---|---|
| Turn off dark theme, 3 steps | 14 s, with Settings left on another page | 14 s | None |
| Calendar event with a new title, 5 steps | 6 s, started from chat | 6 s | None while running |
| Settings search with a new word, 4 steps | 4 s | 7 s | None |

There is no notes app on this phone, so the third routine is a Settings search.

The benchmark scored 14 of 17, one short of the target. Auto-rotate and dial pad tones fail as before. The third is a sum,
250 + 75, then divided by 5, where Gemini pressed divide before equals. The build that passed it the day before made the same
mistake when run again, so it is the model's answer that varies. Not yet checked: a real send with Allow, and a step that
Gemini has to work out on a phone.
