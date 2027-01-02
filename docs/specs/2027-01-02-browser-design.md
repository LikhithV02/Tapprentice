# Built-in browser: design

Date: 2 January 2027. Status: built, for Android and iPhone. See the results at the end.

## Why

An iPhone lets no app tap in another, but a web page shown inside our own app is ours to use. So on public websites the agent can work by itself on an
iPhone too. On Android it means websites work without screen access.

## What it does

Ask for something on a website, and the chat shows a card with the site and the task. After **Start** the page opens inside the app. The same agent
as on Android reads it and taps, types and scrolls, while you watch. A yellow dot shows each tap. **Stop** is always there. The result goes to the chat.

## Rules

- The safety rules are the same code as for apps: it asks before it submits, posts, orders or deletes, and never fills in passwords or codes.
- Bank, payment and trading sites, and pages that look like a checkout, are not read or touched.
- Captchas are left to you.
- Only `https` pages open. Links that start other apps, such as `upi:`, do nothing.
- Ticking a box or choosing from a list is not asked about, because nothing happens until the form is sent.
- The page gets no way into the app: no bridge, files, camera or location.
- It is not signed in anywhere, and does not share logins with Safari or Chrome. What a site stores stays in this browser.
- "Apps to stay out of" is about apps, not websites.

## How it is built

| Part | Role |
|---|---|
| `shared/web/PageScript` | JavaScript that lists what is on the page and presses, fills and scrolls |
| `shared/web/WebScreen` | Gives the agent a web page in place of a phone screen |
| `shared/web/BrowserController` | One website task at a time: start, stop, questions, result |
| `shared/web/ui` | The screen, with Android's and Apple's own web view |

A square of a board game has no words, so its place and what is drawn in it are described: "square in row 1, column 2, marked x". Android gets a real
touch. Apple offers none, so the page is told of a press instead, and a few sites may ignore that.

## Results

2 January 2027, with real Gemini, on an iPhone 17e simulator and an Android 15 emulator.

| Task | iPhone | Android |
|---|---|---|
| One game on playtictactoe.org | Won | A tie |
| The weather in Bengaluru | Right | Right |
| Fill in and send a practice form | Sent, after Allow | Sent, after Allow |
| Read a page on paypal.com | By tests only | Refused, and not sent to Gemini |

## Limits

- Games and pages drawn as one picture can't be read.
- Sites that need a login, and some that turn away built-in browsers.
- The app has to stay open while it works.
- Content inside frames from other sites, such as embedded videos, is not read.
