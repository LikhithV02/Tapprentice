# Fewer questions, and nothing filtered: design

Date: 2 January 2027. Status: built.

## Nothing stands between you and the agent

The microphone used to drop words that did not sound like a command, or that seemed meant for someone else in the room. Now all that is said while it
is on goes to the agent. The price: people talking nearby can start or change a task, so turn the microphone off when you don't need it.

In chat, Gemini is told to propose what you ask for and let the agent try, not to turn it down for being unusual.

## It asks only before something critical

| Asks | Does not ask |
|---|---|
| Send, call, post, publish, submit, upload | Any other tap, also on something without a name |
| Delete, erase, clear, reset, uninstall | Swipes, sliders, switches and choices |
| Order, buy, book, subscribe, a button with a price | Searching, or saying who a message is for |
| Install, allow, authorise, sign out, block, report | Sign in, accept cookies, share where nothing is written |

A button without a name still asks while something unsent is written on the screen, because it may be Send. A message you approved with Start is sent
without asking again, as before.

Still closed: payment, banking and trading, passwords and codes, unlock requests, Android's permission questions, and the apps you chose.

## It looks where text is not enough

In Chrome, the squares of tic-tac-toe have no names, and the X and O are not in the text Android gives. Where three or more controls have no name, or a
screen has hardly any text, the agent now gets a picture of the screen too (Android 11 or later). No picture is taken of closed apps, payment pages or
screens with a password field.

What is only drawn in a picture can't be checked by the rules above. There the agent is told to ask before it presses something critical, which is weaker
than a rule.

## Results

On an Android 15 emulator, with real Gemini:

| Task | Before | After |
|---|---|---|
| A game on playtictactoe.org in Chrome | Asked at each move (on a phone) | Played to the end, no questions |
| "My eyes hurt, the screen is too bright", spoken | Dropped | Reaches the agent |
| Text a number in Messages | | One question, at Send |

Some apps hide controls from assistants. On Zomato's search page Android gave one line of text, and the search box was missing. When a screen has hardly
anything to use, several nameless controls, or a keyboard but no field, the agent reads it again with the hidden parts included. If that shows more, it
keeps reading that app this way until Tapprentice restarts. Other apps are read as before.
