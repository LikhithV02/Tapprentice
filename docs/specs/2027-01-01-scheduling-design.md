# Stage 4, scheduling: design

Date: 1 January 2027. Status: approved and built. See the results at the end. Builds on [record and repeat](2026-12-31-record-and-repeat-design.md).
Stage 3 is on hold, and nothing here needs it. Screens: page "Stage 4" of <https://claude.ai/artifact/UJPfsKKPVgZocobnmL36PV> (private).

## What it does

You give a saved routine a time. Tapprentice runs it then, once or again and again like a calendar event, with the values you filled in.

Example: turn on dark theme every day at 9 pm.

## The limit that shapes it

**A locked phone can't be tapped.** Tapprentice can't unlock it and will never ask for your PIN. So a planned routine runs at its time
only if the phone is unlocked. Otherwise an alarm asks you to unlock it.

This suits changes that can wait a little, such as a setting. It doesn't suit anything that must happen at an exact minute while you sleep.

## Setting a time

Open a routine and press **Run at a set time**.

- **Time** and **start date**. At first, the next time it is that time.
- **Repeat**, as in a calendar. See below.
- **Values** for the parts that change. They are saved on this phone with the plan.
- **If the phone is locked**: ring an alarm (at first), show a quiet notification, or skip it.

### Repeat

| Choice | What it does |
|---|---|
| Does not repeat | Runs once, on the start date. This is the first choice |
| Every day | Every day at that time |
| Every week | On the weekday of the start date. You can pick more days, such as Monday to Friday |
| Every month | On the date of the start date. In a shorter month, on its last day |
| Custom | Every 2, 3 or more days, weeks or months, up to 99 |

**Ends**: never, on a date, or after a number of times. Each planned time counts, also one that was missed or skipped with Not now, as in a calendar.

The screen says the choice back in one sentence, such as "Every 2 weeks on Friday at 6:00 pm, until 30 June", so a mistake is easy to see before saving.
Changing the time or the repeat affects only later runs. Switching a plan off keeps it, and switching it on again skips what was due meanwhile.

Only saved routines can be planned, because you have checked their steps. To plan something you asked for in chat, save it as a routine first.

## When the time comes

| The phone is | What happens |
|---|---|
| Unlocked and free | The panel says "Dark theme starts in 10 seconds", with **Not now** and **Start now**. Then it runs |
| Locked or asleep | The alarm rings, or a quiet notification says it is waiting. When you unlock, it runs |
| In a call, recording, or running another task | It waits for that to end, for up to 1 hour |
| Still not free after 1 hour | It is marked **Missed**, with the reason. It is not run later |

**Not now** skips this one time. The next planned day is not affected.

### The alarm

It fills the lock screen, with the alarm sound and vibration, and says what is ready to run.

- **Unlock and run** brings up Android's own fingerprint or PIN check. Tapprentice never sees either. The run starts straight after it, without the 10 seconds, because you have just asked for it.
- **In 10 minutes** rings again then, within the hour.
- **Skip** skips this one time.

It rings for 1 minute, then goes quiet and stays as a notification until the hour is over. Unlocking in any other way also works, and then the 10 seconds are
shown, because you may have picked up the phone for something else. It uses the phone's alarm volume, so it can ring at night. Choose the quiet notification for those.

### Why it doesn't ask for your PIN

Considered and left out. App locks don't make up for it: many, and payment apps such as Google Pay, can be opened with the phone's own PIN. Whoever got the stored PIN
could open those too, add a fingerprint, and change the PIN. It would also leave the phone unlocked with nobody there. The alarm needs one touch and none of that.


The result goes to the **Planned** list: when it ran, or why it didn't. A missed or failed run also leaves a notification. A good run does not.

## Guardrails

- Everything in stages 1 and 2 stays: payment, banking and trading apps are blocked, and **delete, call and post still need Allow, every time**. Sending follows the new rule below.
- When a planned run asks for Allow and gets no answer in 2 minutes, that counts as no. The run ends with "I needed you for the last step". Runs you start yourself still wait as long as you like.
- **Never twice.** A run is saved as started before its first tap. If the phone restarts halfway, it is marked Interrupted and not repeated.
- At least 15 minutes between two runs of the same plan, and at most 20 plans.
- If the routine can't find a control, Gemini may help with that step, as it does now.

Planned messages are for one person at a time.

## Sending without asking twice

Decided by the user on 1 January 2027. It replaces "Allow on every send" from stage 2, in chat, routines and planned runs alike.

**When you have said what to send and to whom, it is sent without Allow.** Pressing Start, or saving a plan, is the approval. The card or the plan shows the
person and the whole message first, as it does now.

Just before pressing Send, it checks the screen. All of these must hold, or it asks with Allow as before:

- The message on the screen is exactly the one you approved, and nothing else is attached.
- The person or address on the screen is the one you named, is the only match, and no one else is added.
- The message is your own words, or words you saw in full before pressing Start. If Gemini wrote it during the run, you see it once first.
- The step was found by itself, not worked out by Gemini.
- It is the first send of this run. One approval sends one message.

This covers messages and mail. Delete, call, post and everything about payments stay as they are.

A planned WhatsApp message then goes out by itself, which WhatsApp's rules on automated messaging don't allow. Saving such a plan says so, and that the number can be banned.

`SafetyPolicy` gets the approved person and message with the task, and decides this in one place. Each condition above gets a test that it asks when the condition fails.

## What Android allows

Checked on 1 January 2027 against Android's pages on [alarms](https://developer.android.com/develop/background-work/services/alarms) and
[starting services from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).

- **Exact alarms.** `USE_EXACT_ALARM` is given at install on Android 13 and later, and can't be taken away. Google Play limits which apps may use it,
  which doesn't matter here. Android 12 uses `SCHEDULE_EXACT_ALARM`, and older versions need nothing.
- **A restart clears alarms.** They are set again after a restart, an app update, and a change of time or time zone. 9 pm stays 9 pm wherever you are.
- **The alarm over the lock screen** needs `USE_FULL_SCREEN_INTENT`. Android 14 and later [allow it at install](https://source.android.com/docs/core/permissions/fsi-limits), except that Google
  Play takes it away from most apps. You can switch it off, and then the alarm is an ordinary loud notification. Android shows it over the full screen only while the phone is locked.
- **No microphone.** Android refuses it to a session that starts in the background. Today such a session would ask for it and end at once, so a planned
  run starts without it. You can still type in the panel.
- **Force stop** clears the alarms and turns off screen access. Nothing can run until you open the app, which then says so and sets the alarms again.

**Starting after an unlock.** Android's list does not clearly cover starting the session's background service when you unlock the phone yourself. It was
allowed on an Android 15 emulator. If a phone refuses it, the run uses the screen access service alone, which Android keeps alive anyway, with an ordinary
notification that has **End session**.

## How it is built

| Part | Role |
|---|---|
| `shared/plan/Plan` | Routine, values, time, start date, repeat, end, how long to wait, last result |
| `shared/plan/Repeat` | Works out the next time from the start date, the repeat and the end. Plain Kotlin, and where clock changes are handled |
| `shared/plan/PlanController` | Decides to run, wait, or miss, and saves the result. It knows nothing about Android |
| `shared/plan/ui` | Time and repeat, and the Planned list |
| `androidApp/plan/Alarms` | Sets one alarm, for the nearest plan. Receives it, and restarts, updates and clock changes |
| `TapprenticeApp` | Hears when the phone is unlocked. The message comes from Android's System UI, so the receiver has to be open to other apps. Only the system may send it |
| `androidApp/plan/AlarmActivity` | The alarm over the lock screen |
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
| The phone was off at the time | Missed, unless it is back on and unlocked within the hour |
| The clocks change | A time that is skipped runs later by as much as the clocks moved. A time that comes twice runs once |
| The phone's battery saver delays the app | The late run still has to fit in the hour. If it happens often, the list explains how to allow background use |

## Not in this stage

Starting from chat ("do this every evening"), plain requests without a routine, other triggers such as a place or a notification, several times of day in one plan, repeating every few minutes, every year, and days such as "the second Tuesday".

## Tests

- **Repeat**: once, daily, weekly with several days, every 2 weeks counted from the start date, monthly on the 29th to 31st, each kind of end, past midnight, time zones, both clock changes, the end of a year.
- **Runner**: unlocked, locked then unlocked, alarm answered each way, hour passed, call, other task, Not now, no answer to Allow, restart at every point never runs twice.
- **Database**: version 3 chats and routines survive the upgrade.
- **On a phone**: a plan two minutes ahead with the phone unlocked, one while locked with the alarm, one while locked with the quiet notification, one after a restart, and one that is missed. All with a display setting. Nothing is sent to anyone.

## Done when

The five phone checks do what the table above says, no run happens twice, and all tests pass.

## Decisions to confirm

1. **Only saved routines can be planned**, not plain requests.
2. **An alarm asks you to unlock**, and after 1 hour the run counts as missed. Tapprentice never asks for your PIN.
3. **Repeat works like a calendar**: every day, week or month, or custom, with an end if you want one.
4. **It sends without asking again** when the person and the message are exactly what you approved.
5. **A 10-second warning before every planned run**, so it never takes over the phone while you are using it.

## Results

1 January 2027. Phone: Motorola Edge 40 Neo, Android 15. Emulator: Android 15 with a PIN.

| Check | Where | Result |
|---|---|---|
| Unlocked at the time | Both | Started on the second, 10 seconds' warning, ran. 14 s on the phone, without Gemini |
| Locked, **Unlock and run** | Both | The alarm woke the screen over the lock. After the unlock it ran with no second warning |
| Locked, quiet notification, unlocked by hand | Emulator | The warning came on unlocking, then it ran |
| After a restart | Emulator | The alarm was set again by itself, and it ran on time |
| Missed after an hour, **In 10 minutes**, **Skip**, calls, two at once | Tests only | Pass |
| "Send “Tapprentice test” to myself on WhatsApp" from chat | Phone | Sent in 17 s without asking again |

Android allowed the normal background start in every case. 199 tests pass.

Not checked on a device: a planned message, sending a mail, and how other makers' battery savers treat the alarm.
