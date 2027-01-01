# Stage 3, Excel batches: design

Date: 1 January 2027. Status: on hold since 1 January 2027, because WhatsApp bans accounts for bulk and automated messaging. Nothing is built. Builds on [record and repeat](2026-12-31-record-and-repeat-design.md).
Screens: page "Stage 3" of <https://claude.ai/artifact/UJPfsKKPVgZocobnmL36PV> (private).

## What it does

You pick an Excel or CSV file. Tapprentice does one thing for each row, with that row's values, and keeps track of which rows are
finished. This is called a **batch**.

Example: `tenants.xlsx` has Name, Mobile, Flat and Due. Each tenant gets "Hi Asha, rent for flat 2A is due on 5 January."

## WhatsApp: what it can and can't be

[WhatsApp's rules](https://faq.whatsapp.com/361005896189245) say not to bulk message or auto-message, and that it finds and bans accounts that do.
No design makes hundreds of messages safe, and this one does not try to hide what it does. So for WhatsApp:

- Tapprentice opens the right chat with the message already written, using WhatsApp's own
  [click to chat link](https://faq.whatsapp.com/general/chats/how-to-use-click-to-chat).
- **You press WhatsApp's Send button yourself.** That is one tap per person, the same as pressing Allow.
- It sees that the message has gone, and opens the next chat.
- At most 25 a day to begin with. You can change it up to 50. WhatsApp publishes no safe number, so this only slows you down. It is no protection.

For hundreds of people, the right tool is the WhatsApp Business Platform. It is paid and needs a business account, and it is not part of this app.

## Steps for the user

1. **Pick a file**, from Routines or from the chat screen. Android's own file picker gives access to that one file.
2. **Choose what to do for each row**: a WhatsApp message, or any saved routine.
3. **Match the columns.** A routine's parts, such as *contact* and *message*, are each given a column. A message can be:
   - a column as it is
   - one text with columns in it, such as `Hi [Name], rent for flat [Flat] is due on [Due].`
   - written by Gemini from the columns you choose, such as Name and Instructions. Only those columns are sent to Google, and only when you press the button.
4. **Check every row.** You see each final message in full. Rows with a problem come first and are left out until fixed. You can edit or remove any row.
5. **Start.** The floating panel shows the row, who it is for, **Skip** and **Pause**.
6. **See the result**: Sent, Done, Skipped, Failed or Not sure for each row.

## What is checked before the start

| Problem | What happens |
|---|---|
| A value is empty | The row needs you |
| A phone number is too short, too long, or was damaged by Excel (`9.0E+09`) | The row needs you |
| No country code | Asks once for the whole file, and shows the full numbers |
| The same number or contact twice | The later row needs you |
| A column named like a password, PIN, OTP, CVV or card number | The column can't be used |
| More than 500 rows, or a file over 5 MB | The file is refused, with the reason |

## Running

- Rows run one at a time, in order, through the same `StepRunner` and the same safety rules as everything else.
- **The right person.** For WhatsApp the link carries the full number. For a routine, the name has to match exactly, and two people with the same name fail the row.
- **Other routines** keep Allow on every send, delete, call and post. There is no "allow all".
- Three failed rows one after another pause the batch.
- A payment page pauses the batch, as does a call, or locking the phone.
- It goes on only when you press **Continue**. It never starts by itself the next day.

### Never twice

A row is saved as *in progress* before its chat is opened, and gets its result only after the send is seen. If the app or phone stops in
between, the row becomes **Not sure**. It is never retried by itself. You look in the chat and choose **It was sent** or **Try again**.

A send counts as seen when the message box held exactly this message and is now empty, in the same chat. Anything else is Not sure.

## How it is built

| Part | Role |
|---|---|
| `shared/batch/SheetReader` | Reads `.xlsx` and `.csv` into rows of text. An `.xlsx` is a zip of XML files: Okio opens the zip on Android and iPhone, and a small reader takes the first sheet, shared texts, dates and the saved results of formulas |
| `shared/batch/Batch` | The batch, its rows and their states |
| `shared/batch/RowCheck` | Phone numbers, empty values, repeats, secret columns |
| `shared/batch/MessageText` | Fills columns into a text |
| `shared/batch/BatchRunner` | Runs rows, saves state around each, stops when it should |
| `shared/batch/ui` | The four screens |
| `androidApp` | File picker, and opening a WhatsApp chat |

One new library, Okio. Apache POI, the usual Excel library, is made for desktop Java and would not run on iPhone.

The database gets its next version, with `batches` and `batch_rows`. The file itself is not kept. Deleting a batch deletes its rows.

Gemini never sees the file. It can't start a batch from chat in this stage.

## When something goes wrong

| Problem | What happens |
|---|---|
| The file is protected, damaged, or an old `.xls` | Says so, and asks for `.xlsx` or `.csv` |
| The number is not on WhatsApp | The row fails with that reason, and the next one starts |
| WhatsApp is not installed | Says so before starting |
| You edit the message in WhatsApp before sending | The row is Not sure, because the text no longer matches |
| No internet | The batch pauses. WhatsApp may hold the message and send it later, so that row is Not sure |

## Not in this stage

Schedules, pictures and attachments, replies, Google Sheets, several sheets, starting from chat, and the WhatsApp Business Platform.

## Tests

- **Reader**: files saved by Excel, Google Sheets and LibreOffice; dates, formulas, leading zeros, emoji, Hindi and Kannada; commas and line breaks in CSV; damaged files; a zip that unpacks to far more than its size.
- **Checks**: each line of the table above.
- **Runner**: a stop at every point of a row never sends twice; three failures pause; a payment page pauses; the daily limit holds past a restart.
- **Database**: version 3 chats and routines survive the upgrade.
- **On a phone**: a file of 3 rows that all go to your own number, and a 5-row batch of calendar events. No one else is messaged.

## Done when

Both phone batches finish with the right result for every row, closing the app halfway leads to no double send, and all tests pass.

## Decisions to confirm

1. **In WhatsApp you press Send yourself**, and Tapprentice does everything before and after it.
2. **25 a day**, which you can raise to 50.
3. **Gemini writes messages only if you ask**, and then sees only the columns you choose.
