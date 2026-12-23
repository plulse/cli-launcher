# CLI Launcher

A terminal style home screen for Android 13 and later, made for a Galaxy Z Flip7. No internet permission. The only library in the app is Android's own `androidx.window`, for the fold.

- `app/src/main/java/local/clilauncher/`: `MainActivity` (home and prompt), `Drawer`, `Apps`, `Notes` (notifications), `Timer`, `CoverWidget` (front screen), `Store` (settings), `Logic` (sums, search, commands).
- Two editions: `full`, and `basic` without notification access. Play Protect blocks `full` when it is installed from a download, so install that one with `adb install -r`.
- `Extras.kt` there holds the background picture and music controls.
- `design/mockup.html`: the design it was built from. Earlier versions are in the git history.
- `./release.sh 1.0.1 "What changed"`: test, build, commit and tag.
- `./undo.sh 1.0.0 1.0.3`: release the code of 1.0.0 again as 1.0.3.
- To publish: push `main`, then in GitHub open Actions > Release > Run workflow. It needs the `SIGNING_KEY` secret, which is `tar cz release.jks signing.properties | base64 -w0`.

Android won't install a lower build number over a higher one, or an APK signed with a different key. So an undo is a new build, the number in `BUILD` only goes up, and the signing key (`release.jks` and `signing.properties`, never committed) must be kept safe.

To restore from the backup: `git clone cli-launcher-history.bundle cli-launcher`, then put the two signing files in it.

Building needs JDK 21, Gradle 8.14 and the Android SDK (platform 36). Tests need no phone: `gradle testFullDebugUnitTest` saves pictures to `app/build/shots`.

Font: Hack, see `licences/Hack.md`.
