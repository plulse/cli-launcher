# What the watch and the launcher say to each other

CLI Watch is `ef524b80-8723-4fef-86e3-692678ab2369`. The launcher is `local.clilauncher`. They talk through the Pebble app on the phone, with PebbleKit 2. Change this page first, then both sides.

Every message is a dictionary with `KIND`. The launcher gets every number as 32 bits, whatever it was sent as.

| Key | Name | Type | What |
|---|---|---|---|
| 1 | `KIND` | number | Which message it is |
| 2 | `VERSION` | number | Of these rules: 1. In `HELLO` and `STATE` |
| 3 | `ID` | text | 16 letters and digits the launcher makes from a task and when it is due. The watch only sends it back |
| 4 | `DONE` | number | 1 to tick, 0 to take the tick back |
| 5 | `MINUTES` | number | 1 to 999, or 0 for off |
| 6 | `TIMER` | number | When the timer ends, in seconds since 1970, or 0 when there is none |
| 7 | `COMMAND` | text | A command, exactly as the launcher sent it |
| 8 | `LINES` | text | Tasks and commands, see below |
| 9 | `SAID` | text | A short answer, at most 60 bytes |

## From the watch

| `KIND` | Name | With | The launcher |
|---|---|---|---|
| 1 | `HELLO` | `VERSION` | answers with `STATE`. Sent when CLI Watch opens |
| 2 | `TICK` | `ID`, `DONE` | makes the task so, unless it already is, and sends `STATE`. So a message that comes twice does no harm |
| 3 | `TIMER` | `MINUTES` | starts or stops the timer and sends `STATE` |
| 4 | `RUN` | `COMMAND` | runs it only if it is one of those the owner chose for the watch now, and answers with `SAID` |

A `TICK` with an unknown `ID`, such as for a repeating task that has moved on, changes nothing and is answered with `STATE`. After a tick the same task can come back under a new `ID`, so each `STATE` stands by itself.

A message the launcher can't use is refused (nack). The watch keeps nothing to send later: what doesn't arrive is shown as not sent.

## From the launcher

| `KIND` | Name | With |
|---|---|---|
| 10 | `STATE` | `VERSION`, `TIMER`, `LINES`. Everything at once, so the watch never shows half a list. Also sent when something changes while CLI Watch is open |
| 11 | `SAID` | `SAID` |

`LINES` is one text of at most 4000 bytes. Lines end with a line feed and fields are parted by tabs, so neither may be inside a field: put a space there. Nothing is cut in the middle of a letter. Commands come first, then tasks, then `M`. If it would be too long, tasks are left out from the end and counted in `M`.

- `T`, id, marks, when, words: a task. The marks are `d` when ticked and `l` when late, or empty. When is ready to show, such as `14:00`, `yesterday` or `3/5` for how far a task is with its target, at most 20 bytes, or empty. Words are at most 120 bytes.
- `C`, command: one the owner chose, at most 30 bytes. At most 8.
- `M`, number: how many open tasks are not in the list. Left out when there are none.

The tasks are those that are late, those due today, and those ticked today, at most 30, in the order to show them. An unknown line is skipped.

## Timeline

The launcher puts open tasks with a time on the timeline itself.
