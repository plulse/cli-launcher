# The notes file

Notes and tasks are shared between apps through one JSON file, usually in a cloud drive. Every app keeps its own full copy and joins it with the file. `cases.json` has the merges every app must get right, and each app runs them in its tests.

```json
{"app":"cli-notes","version":1,"items":[
  {"id":"<uuid>","kind":"task","text":"order plate","done":false,"made":1766620800000,"changed":1766620800000,"deleted":false}
]}
```

- `app` has to be the first key: that is how an app knows the file is ours. Any other file is refused and never overwritten.
- `kind` is `note` or `task`. `made` and `changed` are milliseconds since 1970, UTC.
- Items show in order of `made`, then `id`. A new one gets a `made` later than every other.

## Changing something

- Set `changed` to now, or to one more than it was if that is later.
- Deleting keeps the item with `deleted` true, an empty `text`, `done` false and no other details. It is dropped 366 days later.

## Joining two copies

For each `id` the whole item with the later `changed` wins. Details from two copies are never mixed. A tie goes to the higher of `deleted`, `done`, `text`, then the other details written as JSON with their names in order.

## Saving

Read the file, join it with your own copy, and write only if the file is missing something. A cloud drive can lose or delay an upload, so a change counts as saved only once a later read has it. An empty or half-written file counts as empty, because each app can fill it again. Keep your own copy until then.

## Adding details

An app keeps every detail of an item it does not know, and writes it back unchanged. The launcher does this from 1.12.1. Before that it dropped them.

- New details are optional, and hold text, whole numbers, true or false, or lists of those.
- Write them down here first. The launcher learns to read them before another app starts to write them.
- Do not add new kinds or change what a detail means without raising `version`. An app refuses a version it does not know.

No further details are in use yet.
