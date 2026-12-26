# The notes file

Notes and tasks are shared between apps through one JSON file, usually in a cloud drive. Every app keeps its own full copy and joins it with the file. `cases.json` has the merges every app must get right, and each app runs them in its tests.

```json
{"app":"cli-notes","version":1,"items":[
  {"id":"<uuid>","kind":"task","text":"order plate","done":false,"made":1766620800000,"changed":1766620800000,"deleted":false}
]}
```

- `app` has to be the first key: that is how an app knows the file is ours. Any other file is refused and never overwritten.
- `kind` is `note` or `task`. `made` and `changed` are milliseconds since 1970, UTC.
- Items are kept in order of `made`, then `id`. A new one gets a `made` later than every other.

## Changing something

- Set `changed` to now, or to one more than it was if that is later.
- Deleting keeps the item with `deleted` true, an empty `text`, `done` false and no other details. It is dropped 366 days later.
- Clearing away ticked tasks does the same, but keeps two details, `was` and `finished`, so that they still count as done. See below.

## Joining two copies

For each `id` the whole item with the later `changed` wins. Details from two copies are never mixed. A tie goes to the higher of `deleted`, `done`, `text`, then the other details written as JSON with their names in order. Text is compared by UTF-16 unit, as Kotlin and JavaScript do with `<`. Rust and Python do not, which matters for emoji. The JSON has no spaces and writes `/` as `\/`, and an item with no other details counts as empty text, not `{}`.

## Saving

Read the file, join it with your own copy, and write only if the file is missing something. A cloud drive can lose or delay an upload, so a change counts as saved only once a later read has it. An empty or half-written file counts as empty, because each app can fill it again. Keep your own copy until then.

## Adding details

An app keeps every detail of an item it does not know, and writes it back unchanged. The launcher does this from 1.12.1. Before that it dropped them.

- New details are optional, and hold text, whole numbers, true or false, or lists of those.
- Write them down here first. The launcher learns to read them before another app starts to write them.
- Do not add new kinds or change what a detail means without raising `version`. An app refuses a version it does not know.

## Details in use

The launcher reads and writes these from 1.13.0.

| Name | On | Holds |
|---|---|---|
| `due` | tasks | `"2027-01-05"` for a day, or `"2027-01-05T14:00"` with a time. It is local time, with no time zone, so 2pm stays 2pm. |
| `repeat` | tasks | `"1 day"`, `"2 week"`, `"1 month 31"`, `"weekday"` or, from 1.15.0, `"mon wed fri"`: how often it comes round. From 1.14.0, see below. |
| `slot` | tasks | Written like `due`: when a repeating task was meant to be, if just this one was moved. From 1.14.0, see below. |
| `last` | tasks | A list: the day a repeating task was last ticked, its `due` before that, and its `slot` if it had one. From 1.14.1, see below. |
| `finished` | tasks | A list of the days it was ticked, such as `["2027-01-05"]`, oldest first. From 1.15.0, see below. |
| `was` | cleared tasks | The `text` it had. From 1.15.0, see below. |
| `pinned` | both | `true`. Taken away when it is unpinned. |
| `place` | both | A whole number that takes over from `made` in the order below. Taken as `made` when missing. |

A detail of the wrong type or form, such as `"true"`, `"15"` or `"2027-01-05T14:00:00Z"`, counts as missing, but stays in the file. Leave out a detail rather than writing `null` or an empty text.

**Repeating.** `repeat` is a number from 1 to 999 without leading zeros, then `day`, `week` or `month`. A month is followed by the day of the month, 1 to 31, and months that are too short use their last day. A year is 12 months. `"weekday"` is Monday to Friday. Chosen days are two to six of `mon tue wed thu fri sat sun`, in that order, each once, with one space between them. The app writes Monday to Friday as `"weekday"`, all seven as `"1 day"` and one as `"1 week"`. A repeat counts as missing on a note, or without a `due` that can be read.

- **Ticking** a repeating task leaves `done` as `false`, sets `due` to the next time, takes `slot` away, and writes `last`. It stays the same item, so ticking it on two devices can't make two.
- **Ticked for today.** While the day in `last` is today and `due` is after today, show it as ticked, though `done` is `false`. Ticking it again then puts `due` and `slot` back from `last` and takes `last` away. If it was behind and has only caught up to today, it is open and can be ticked again. Don't clear these away with the ticked tasks. "Today" is by the clock of the device.
- Any other change to `due`, `repeat` or `slot` takes `last` away.
- **The next time** is counted in steps from `slot`, or from `due` without one, and has the same time of day, or none. For `"weekday"` and chosen days the steps are single days, and only those days count. It is the first that is later than both `slot` and `due` and is not overdue. A day counts from its midnight, and is overdue once it is over. A time is overdue once it has passed.
- **Moving just this one** changes `due` and puts the old `due` in `slot`, unless there is a `slot` already, which stays. If `due` is moved back to `slot`, `slot` is taken away.
- **Changing how it repeats** sets `due` and `repeat` and takes `slot` away. Taking away `due` takes all three.
- A ticked one, with `done` as `true`, was ticked by an app that doesn't know about repeating. Show it as ticked. Unticking it only sets `done`.

`repeats.json` has examples of the next time, and `ticks.json` of ticking: the details before, and after.

**Done.** `finished` is a record of what was done, for lists such as "this week".

- Ticking a task adds today to the end, by the clock of the device. This goes for all tasks, repeating or not. The same day can be there twice, when a repeating task catches up and is then ticked again. Keep the latest 100.
- Unticking takes the last day away again. For a repeating task, only if that is today. When the list is empty, take the detail away.
- Nothing else changes it.
- **Clearing away ticked tasks** makes each one deleted, with `was` as its old `text` and `finished` as it was, and no other details. Deleting a single task keeps neither, ticked or not.
- An app that doesn't know this leaves gaps. So a task with `done` as `true` and no `finished` counts as done on the day of `changed`, and a repeating one also on the day in `last`. Clearing writes that day to `finished`.

`ticks.json` has examples for ticking, and `clears.json` for clearing: the item before, and after, without `changed`. `done` in `ticks.json` is given where it was `true` before, and `ticked` is how the task shows after.

**Streaks.** `streak <words>` says how many times in a row a repeating task was done. It is worked out from `finished` and the days that count as done above, and nothing new is written down.

- The days it falls on are counted both ways from `slot`, or from `due` without one, by the `repeat` it has now. Times of day don't matter. Each such day has a stretch that lasts until the day before the next one.
- Each day it was ticked, taken once and in order, fills the stretch it is in. If that one is filled already, it fills the next one, because it was done early.
- The streak is the number of filled stretches in a row up to now. The one that today is in breaks nothing while it is still open. `best` is the longest there has been.
- With 100 days in `finished` and a streak that reaches the first of them, it says `100 or more in a row`, since older days are not kept.
- The answer is `4 in a row, best 9`, or `not ticked yet`. Under it are the last five weeks, Monday to Sunday: `x` for a day it was ticked, `-` for a day it fell on whose stretch passed empty, though not before the first tick, `o` for the one still to do, if `due` is not after today, and `.` for the rest.
- Words are looked for as in `search`, among tasks that are not ticked for good. One with exactly those words wins. With several, list them. `streak` alone lists every repeating task.

`streaks.json` has examples: `words` is the answer and `weeks` the five lines.

**Weekly review.** `week` shows three lists: `done in the last 7 days`, `overdue` and `due in the next 7 days`. Both sevens count today. An empty list says `nothing`.

- Done has each text once, in the order they were first done in those days, then by `made`, and `, 4 times` if it was more than one day. It includes tasks cleared away as done.
- Overdue and due have open tasks, soonest first. A repeating one shows once, on its next date, also when it was ticked today.

`week.json` has examples.

**Order.** Pinned items first, then by `place`, then by `id`. Ticked tasks may be shown after the others.

To move an item, change only that item where possible, since a change to its neighbours could beat an edit of them on another device:

- Between two others: the number halfway between their places, rounded down. Before the first: its place less 1000. After the last: its place plus 1000.
- With no whole number free between them: the place before plus 1. Then each item after it whose place is not higher than the one before it gets that one plus 1, stopping at the first that is.
- Neighbours are the ones it is shown among: pinned with pinned, and ticked with ticked if those are shown apart.

`shown.json` has examples of the order. `moves.json` has moves: `places` as shown before, and `result` as shown after.

**Lines.** `text` may hold line breaks (`\n`) in notes. An app that edits a note keeps them. A task is one line.

**Tags** are part of `text`: `#`, at the start or after a space, then letters, digits, `_` or `-`, with at least one letter, so `#6` is not a tag. Capitals make no difference.

**Notifications.** A task with a time can notify when it comes. Whether it does is a setting on each device and is never in the file.
