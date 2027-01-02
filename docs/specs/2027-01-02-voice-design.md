# Voice in reach: design

Date: 2 January 2027. Status: built, Android only.

| Where | What it does | The microphone closes |
|---|---|---|
| Microphone in the message box | Sends one spoken message to the open chat. Needs no screen access | After that message, or 8 seconds without speech |
| Button beside it | Starts a voice session: the app leaves and the panel at the top listens | After a minute without speech or a task, or with ✕ |
| Floating button over every app | The same session, from anywhere | After 8 seconds. If nothing was asked, the panel becomes the button again |

Both buttons in the message box make way for Send as soon as something is typed. The session button is gone from Settings. "Do it for me" and "Show me
how" stay there, are now remembered, and count for voice sessions.

## The floating button

- Off until turned on in Settings. It is drawn by screen access, so it needs no "draw over other apps" permission, and returns after a restart.
- The microphone is off until it is tapped. It does not wait for a spoken name.
- It rests at the left or right edge, where it was dragged to, and moves up for the keyboard.
- It hides while the phone is locked, while a session or a recording is on, and inside Tapprentice.
- Android may refuse the microphone to a service started from another app. The session then starts without that type, and screen access allows it.

Opening Tapprentice ends a voice session, unless a task is running.

## iPhone

An iPhone app can't draw over other apps, so the session and the floating button can't exist there. The chat microphone could, and is not built yet.
