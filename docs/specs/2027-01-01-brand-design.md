# Brand and app look: design

Date: 1 January 2027. Status: approved and in the app. Checked on an emulator, not yet on a phone.
Boards: <https://claude.ai/artifact/UJPfsKKPVgZocobnmL36PV> (private). Logo files: [docs/brand](../brand).

## The idea

Workwear. An apprentice in a blue work jacket, and a tailor's chalk mark that shows where to work. The line is **Show it once.**

## Logo

A T that is also a finger coming down on a tap. The ideas came from Gemini's Nano Banana 3, which makes pixel images only, so the
chosen one was redrawn by hand as a vector.

- Keep the gap between the stem and the dot. Without it the mark fails in one colour.
- Keep half the bar's height free on every side.
- The dot is chalk yellow on blue, dark or white. On yellow, or in one colour, it matches the T.

## Colours

| Role | Light | Dark | Replaces in `AppColors` |
|---|---|---|---|
| Page | `#F4F6FC` | `#0C1224` | `bg` |
| Card | `#FFFFFF` | `#151D36` | `surf0`, `surf1` |
| Sunken | `#E6EBF8` | `#222C4D` | `surf2`, `surf3`, `surf4` |
| Line | `#CDD5E8` | `#35426A` | `border`, `border2` |
| Ink | `#101935` | `#EEF2FF` | `txt0` |
| Soft ink | `#4B5573` | `#AAB5D4` | `txt1`, `txt2`, `txt3` |
| Action | `#1F48C7` | `#9DB4FF` | `accent` |
| On action | `#FFFFFF` | `#0C1224` | `surf0` when used as button text |
| Tint | `#E0E8FF` | `#24315C` | `accentDim` |
| Done | `#0E6847` | `#6FD3A6` | `green` |
| Careful | `#854800` on `#FFF0D0` | `#FFBE78` on `#3A2A18` | `amber`, `amberDim` |
| Stop | `#B3261E` | `#FF9C94` | `pink` |
| Chalk | `#FFC83D` | `#FFC83D` | New. Where it is tapping or working now. Never text on a light background |

The text pairs used on the boards were measured at 6:1 or better. 4.5:1 is the usual minimum. A state always has a word or an icon as well as its colour.

## Type

**Bricolage Grotesque** for the welcome line, page titles and the name. **Figtree** for everything else. Both are under the
SIL Open Font License, so the font files and their licences ship in the app. Scripts they don't cover, such as Hindi and
Kannada, use the phone's own font.

Sizes: 32/36, 24/28, 18/24, 16/24, and 14/20 as the smallest. They follow the phone's text size setting.

## Shape

Corners: 14 for buttons and fields, 20 for cards, 24 for the floating panel. Buttons are at least 48 high. Cards and the
floating panel have a line and no shadow. A shadow would make the panel's window larger, and it would block taps meant for the app below.

Steps are joined by a dashed stitch, and a chalk dot marks the current one. This is the one decoration.

## Words

Plain, first person, and short. Buttons say what happens: **Start**, **Allow**, **Don't send**. It says "I've stopped", not "An error occurred".

## Putting it in the app

1. `AppColors` and `Theme`: the roles above, fonts as Compose resources, one set of text styles.
2. `shared/ui`: one Button, Card, Field, Status, Step list and Notice. Today chat, routines, settings and the panel each have their own copies.
3. Restyle chat, routines, review, settings, the floating panel and the recording bar. What they do does not change.
4. Launcher icon, themed icon and notification icon.

Checked by: all tests, screenshots of each screen in light and dark at normal and 1.3 text size, and a look on a phone.
