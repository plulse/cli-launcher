# CLI Launcher

A home screen for the owner's Galaxy Z Flip7 (Android 17, One UI 9), styled on a command line. `README.md` says what each file does. CLI Desktop (`plulse/cli-desktop`), CLI Keyboard (`plulse/cli-keyboard`), CLI Dictionary (`plulse/cli-dictionary`), CLI GIFs (`plulse/cli-gifs`) and CLI Touch (`plulse/cli-touch`) are its siblings, each worked on in its own threads of the same project.

## The same in all six apps

CLI Launcher, CLI Desktop, CLI Keyboard, CLI Dictionary, CLI GIFs and CLI Touch carry this part word for word. Change it in `plulse/cli-launcher` first, then start a thread for each of the other five apps to copy it.

- **Pushing:** finished, tested commits go to `main` without asking. Push once per finished update, not after each step, and to one branch at a time, so that GitHub doesn't test the same code twice. Try things out on a separate branch. No pull requests unless asked, and never rewrite history or move a tag without asking.
- **Versions:** up 0.1 for features, 0.0.1 for fixes. Nothing else.
- **Testing:** GitHub tests every push that changes more than text. Each change is tested once: a release uses the pass that same code already has, on any branch, and only runs what is missing. Run the tests a change needs here before pushing, a new test alone before the rest, and look at pictures of any screen that changed. Slow tests that only matter to a release run before a release.
- **When a test fails on GitHub:** read the full log and any crash log before changing anything, and have the test print them if it doesn't. If the cause is still not clear, try several fixes at once on a separate branch, instead of one after another.
- **Virtual phone:** Android's emulator 37.3 crashes when an app is left, as Android saves a picture of it. It isn't the app's fault. So a phone test first makes a small helper app the phone's owner (`dpm set-device-owner`), which forbids those pictures with `setScreenCaptureDisabled`. `phone/pebble` and `install` in `phone/test.py` in `plulse/cli-launcher` show how. A phone test without that leaves the app last, after everything else is checked.
- **Releasing:** only when the owner says so, such as "release 1.15.0". Yes to a feature or a plan is not yes to a release. GitHub builds, signs, checks and publishes. Then download the published file, check its version, key and permissions, and only then say it can be installed.
- **After each release:** once it is checked, review it in the same reply: what was done, how it was done, how long each part took, what went wrong or was done twice, and what would make the next one quicker or better. Measure from the run times, commits and the thread's record, and say what is an estimate. Keep it to about a page, with at most three improvements, best first, and what each would save. Say so if there are none. Don't make them until the owner picks. If one would help the other apps, start a thread for each of them once it is picked.
- **Waiting:** wait to be told when a run is finished instead of checking again and again, because each check rereads the whole conversation. If nothing will tell you, set one check-in for just after the run should end. The usual times are under Building and testing, Tests or Releasing below.
- **Replies:** tag important claims 🟢 **[Certain]** with hard evidence, 🟡 **[Likely]** for a strong inference, 🔴 **[Guessing]** when filling a gap. Use APA references for outside sources. Point out better options. Any length is fine, but don't repeat things at the end. Say plainly what was not tested, and what the owner has to try.
- **Public repository:** never commit signing keys, real names, email addresses or real notes. Test data is made up.
- **Keys:** the signing key stays the same for good, or installed copies can't update.
- **Threads:** work happens in threads of the **CLI apps** project. Start a new thread for each app and batch of work, named after it, such as "Launcher 1.16: checklists on PC".
- **New app:** at the start, ask the owner for all of its setup in one list: the repository, the Claude app's access to it as a step of its own, the signing key as a secret, and any website the building needs. As soon as the repository exists, check that it can be pushed to, and say so straight away if it can't. Build what doesn't need them meanwhile.
- **Shared tables:** when numbers in `answers/` in `plulse/cli-launcher` are new or change, the owner checks them before the other apps start to copy them.
- **Shared notes file:** its rules are in `notes-format/` in `plulse/cli-launcher`. Change them there first.

## Turned down

Don't suggest these again: lock screen work, a job timer, a calendar page, preset routines, a tasks page in the home panel, KDE Connect, and `site` and `tdv` commands.

## Always

- No internet permission. The notes file goes through Android's file picker, and a cloud drive's own app moves it.
- Never commit `release.jks`, `signing.properties` or `dist/`.
- An installed app has to survive every update. `Store` only gains keys, and `BUILD` only goes up.
- `notes-format/` belongs here. The other apps follow it, so write a new detail there first, with cases in its `.json` files that every app tests, and start a thread for CLI Desktop to follow it before it is released.
- `answers/` belongs here too: what CLI Launcher, CLI Desktop and CLI Keyboard must answer for sums, units, steel and bolts. Change it here first, then start a thread for each app that has to follow.
- Ask before anything on the phone starts to need a new permission.

## Building and testing

Needs JDK 21, Gradle 8.14 and Android SDK 36, with `ANDROID_HOME` set.

- All tests: `gradle testFullDebugUnitTest` (about 2 minutes). One: add `--tests '*DueTest'`. Pictures of each screen land in `app/build/shots`, so look at them after changing a screen.
- Anything that moves by itself, like the palace, needs `ShadowChoreographer.setPaused(true)` in its test, or waiting for it never ends.
- `Screen` in the tests drives the real screens: `type("task x")`, `tap("done")`, `texts()`, `shot("name")`.
- Every push that changes more than text is tested on GitHub (`test.yml`, about 7 minutes, so check in after 8), also on two virtual phones with Android 17, which each do half of `phone/test.py` at the same time (`HALVES` there). That one covers alarms with the screen off, the hourly check, the palace and its backup, a restart, time zones, marking a missed day, large text, crashes, and a text and a call spoken to CLI Watch. The pretend Pebble app in `phone/pebble` owns the virtual phone and forbids pictures of apps, so that the emulator doesn't crash when one is left. Its pictures are kept with the run as `phone-pictures-first` and `-second`, with small copies in the logs: save the log of each phone job and run `python3 phone/pictures.py read <log> <folder>`.
- To retry only some parts of the phone test, commit with `[skip ci]` at the end of the first line so that the push isn't tested, push to a branch, then `gh api -X POST repos/plulse/cli-launcher/actions/workflows/test.yml/dispatches -f ref=<branch> -f 'inputs[parts]=alarms watch'` (about 5 minutes, so check in after 6). The parts are the functions in `phone/test.py`: alarms, zone, missed, file, palace, computer, large, watch, restart, crash, ring. It never counts for a release. Put the finished work in a commit without `[skip ci]`, so that `main` gets the whole test.
- CLI Watch, in `watch/`, has its own thread and its own test: `watch/test/run.sh` (about half a minute, needs `pebble-tool` and the Pebble SDK, which the top of the script names). GitHub runs it when `watch/` changes (`watch.yml`, about 1.5 minutes), and a push that changes nothing else skips the launcher's tests. What the watch and the launcher say to each other is in `watch/messages.md`: change that first, then both sides. Its watch face, CLI Face, is in `watch/face/` with a test of its own, `watch/face/test/run.sh`, which the same workflow runs beside the other.
- What only the real phone shows: the fold, the front screen, Samsung's own settings, Shizuku, AnkiDroid and the cloud drive. Say so, and ask the owner to try it.

## Releasing

1. Push the finished work. Its Test on GitHub has to have passed or still be running (`tools/tested.sh` says which).
2. `./release.sh 1.15.0 "What changed"`. It writes `CHANGELOG.md`, commits and tags, and builds a copy in `dist/` if the signing files are here. The notes are what people read in Obtainium.
3. Push `main`, not the tag: GitHub makes the tag. Then run the Release workflow. It takes about 2.5 minutes if the code has already passed, so check in after 3. It builds while it waits for a test that is still running, or tests the code itself if nothing has. It signs with the `SIGNING_KEY` secret, checks the version and the key, and publishes only if the tests pass.
4. Check that the release is the latest one, then tell the owner to update in Obtainium.

To go back, `./undo.sh 1.14.1 1.15.1` releases old code as a new version.
