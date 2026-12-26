# CLI Launcher

A home screen for the owner's Galaxy Z Flip7 (Android 17, One UI 9), styled on a command line. `README.md` says what each file does. CLI Desktop (`plulse/cli-desktop`) and CLI Keyboard (`plulse/cli-keyboard`) are its siblings, each built in its own session.

## The owner's rules

- Finished, tested commits go to `main` without asking. **Release only when they say so**, such as "release 1.15.0".
- New features raise the version by 0.1, fixes by 0.0.1. Nothing else.
- In replies, tag important claims 🟢 **[Certain]** with hard evidence, 🟡 **[Likely]** for a strong inference, 🔴 **[Guessing]** when filling a gap. Use APA references for outside sources. Point out better options. Any length is fine, but don't repeat things at the end.
- Turned down, so don't suggest again: lock screen work, a job timer, a calendar page, preset routines, a tasks page in the home panel, KDE Connect, and `site` and `tdv` commands.

## Always

- No internet permission. The notes file goes through Android's file picker, and a cloud drive's own app moves it.
- The repository is public. Never commit `release.jks`, `signing.properties` or `dist/`, real names, email addresses, or real notes. Test data is made up.
- An installed app has to survive every update. `Store` only gains keys, `BUILD` only goes up, and the signing key stays the same.
- `notes-format/` belongs here. The other apps follow it, so write a new detail there first, with cases in its `.json` files that every app tests, and tell the CLI Desktop session before it is released.
- Ask before anything on the phone starts to need a new permission.

## Building and testing

Needs JDK 21, Gradle 8.14 and Android SDK 36, with `ANDROID_HOME` set.

- All tests: `gradle testFullDebugUnitTest` (about 2 minutes). One: add `--tests '*DueTest'`. Pictures of each screen land in `app/build/shots`, so look at them after changing a screen.
- `Screen` in the tests drives the real screens: `type("task x")`, `tap("done")`, `texts()`, `shot("name")`.
- Every push that changes more than text is tested on GitHub (`test.yml`, about 8 minutes), also on a virtual phone with Android 17 (`phone/test.py`). That one covers alarms with the screen off, the hourly check, a restart, time zones and crashes. Its pictures are kept with the run as `phone-pictures`.
- What only the real phone shows: the fold, the front screen, Samsung's own settings, Shizuku, AnkiDroid and the cloud drive. Say so, and ask the owner to try it.

## Releasing

1. Wait until the newest Test of `main` has passed on GitHub.
2. `./release.sh 1.15.0 "What changed"`. It builds, writes `CHANGELOG.md`, commits and tags. The notes are what people read in Obtainium.
3. Push `main`, not the tag: GitHub makes the tag. Then run the Release workflow. It tests again, signs with the `SIGNING_KEY` secret, checks the version and the key, and publishes.
4. Check that the release is the latest one, then tell the owner to update in Obtainium.

To go back, `./undo.sh 1.14.1 1.15.1` releases old code as a new version.
