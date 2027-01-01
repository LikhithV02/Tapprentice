# Stage 4, scheduling: design

Date: 1 January 2027. Status: waiting for approval. Builds on [record and repeat](2026-12-31-record-and-repeat-design.md).
Stage 3 is on hold, and nothing here needs it. Screens: page "Stage 4" of <https://claude.ai/artifact/UJPfsKKPVgZocobnmL36PV> (private).

## What it does

You give a saved routine a time. Tapprentice runs it then, once or on chosen days, with the values you filled in.

Example: turn on dark theme every day at 9 pm.

## The limit that shapes it

**A locked phone can't be tapped.** Tapprentice can't unlock it and will never ask for your PIN. So a planned routine runs at its time
only if the phone is unlocked. Otherwise it waits for you to unlock it, or is missed.

This suits changes that can wait a little, such as a setting. It doesn't suit anything that must happen at an exact minute while you sleep.

## Setting a time

Open a routine and press **Run at a set time**.

- **Time**, and **days**. With no days chosen, it runs once, the next time it is that time.
- **Values** for the parts that change. They are saved on this phone with the plan.
- **If the phone is locked**: wait up to 15 minutes, 1 hour (at first) or 4 hours, or skip it.

Only saved routines can be planned, because you have checked their steps. To plan something you asked for in chat, save it as a routine first.

## When the time comes

| The phone is | What happens |
|---|---|
| Unlocked and free | The panel says "Dark theme starts in 10 seconds", with **Not now** and **Start now**. Then it runs |
| Locked or asleep | A notification says it is waiting. When you unlock, the same 10 seconds start |
| In a call, recording, or running another task | It waits for that to end, within the same limit |
| Still not free when the limit ends | It is marked **Missed**, with the reason. It is not run later |

**Not now** skips this one time. The next planned day is not affected.

The result goes to the **Planned** list: when it ran, or why it didn't. A missed or failed run also leaves a notification. A good run does not.

## Guardrails

- Everything in stages 1 and 2 stays: payment, banking and trading apps are blocked, and **send, delete, call and post still need Allow, every time**.
- When a planned run asks for Allow and gets no answer in 2 minutes, that counts as no. The run ends with "I needed you for the last step". Runs you start yourself still wait as long as you like.
- **Never twice.** A run is saved as started before its first tap. If the phone restarts halfway, it is marked Interrupted and not repeated.
- At least 15 minutes between two runs of the same plan, and at most 20 plans.
- If the routine can't find a control, Gemini may help with that step, as it does now.

Planned messages are for one person at a time, each with your Allow. This is not a way around WhatsApp's rules on automated messaging.

## What Android allows

Checked on 1 January 2027 against Android's pages on [alarms](https://developer.android.com/develop/background-work/services/alarms) and
[starting services from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).

- **Exact alarms.** `USE_EXACT_ALARM` is given at install on Android 13 and later, and can't be taken away. Google Play limits which apps may use it,
  which doesn't matter here. Android 12 uses `SCHEDULE_EXACT_ALARM`, and older versions need nothing.
- **A restart clears alarms.** They are set again after a restart, an app update, and a change of time or time zone. 9 pm stays 9 pm wherever you are.
- **No microphone.** Android refuses it to a session that starts in the background. Today such a session would ask for it and end at once, so a planned
  run starts without it. You can still type in the panel.
- **Force stop** clears the alarms and turns off screen access. Nothing can run until you open the app, which then says so and sets the alarms again.

**To try first, before building the rest:** an exact alarm may start the session's background service, but Android's list does not clearly cover starting it
when you unlock the phone. If it is refused, the run uses the screen access service alone, which Android keeps alive anyway, with an ordinary
notification that has **End session**.

## How it is built

| Part | Role |
|---|---|
| `shared/plan/Plan` | Routine, values, time, days, how long to wait, last result |
| `shared/plan/NextRun` | Works out the next time. Plain Kotlin, and where clock changes are handled |
| `shared/plan/PlanRunner` | Decides to run, wait, or miss, and saves the result. It knows nothing about Android |
| `shared/plan/ui` | Time and days, and the Planned list |
| `androidApp/plan/Alarms` | Sets one alarm, for the nearest plan. Receives it, and restarts, updates and clock changes |
| `ScreenAgentService` | Says when the phone is unlocked |
| `AgentPanel` | The 10 seconds |

The database gets its next version, with a `plans` table. It refers to the routine, so deleting a routine deletes its plans, and the question before
deleting says how many.

`kotlinx-datetime` is the one new library, for dates and time zones on both Android and iPhone.

On iPhone, no app can tap in other apps, so this design is for Android.

## When something goes wrong

| Problem | What happens |
|---|---|
| Screen access is off | Missed, and the notification opens the right settings page |
| The routine's app was removed | Failed, with that reason |
| Two plans at the same time | One after the other, each with its own 10 seconds |
| The routine was changed and asks for a new value | The plan is paused, and the list says what is missing |
| The phone was off at the time | Missed, unless it is back on and unlocked within the limit |
| The clocks change | A time that is skipped runs at the next minute that exists. A time that comes twice runs once |
| The phone's battery saver delays the app | The late run still has to fit in the limit. If it happens often, the list explains how to allow background use |

## Not in this stage

Starting from chat ("do this every evening"), plain requests without a routine, other triggers such as a place or a notification, several times in one plan, and repeating every few minutes.

## Tests

- **Next time**: days of the week, once only, past midnight, time zones, both clock changes, the end of a year.
- **Runner**: unlocked, locked then unlocked, limit passed, call, other task, Not now, no answer to Allow, restart at every point never runs twice.
- **Database**: version 3 chats and routines survive the upgrade.
- **On a phone**: a plan two minutes ahead with the phone unlocked, one while locked, one after a restart, and one that is missed. All with a display setting. Nothing is sent to anyone.

## Done when

The four phone checks do what the table above says, no run happens twice, and all tests pass.

## Decisions to confirm

1. **Only saved routines can be planned**, not plain requests.
2. **It waits up to 1 hour for you to unlock**, then counts as missed.
3. **A 10-second warning before every planned run**, so it never takes over the phone while you are using it.
