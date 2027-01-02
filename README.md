# CLI Launcher

A terminal style home screen for Android 13 and later, made for a Galaxy Z Flip7. No internet permission. It uses three libraries: Android's own `androidx.window` for the fold, Shizuku's for the wifi, bluetooth, data and kill commands, and PebbleKit 2 for a Pebble watch.

- `app/src/main/java/local/clilauncher/`: `MainActivity` (home and prompt), `Drawer`, `Apps`, `Notes` (notifications, where `quiet <app>` folds an app into one line for all quiet apps), `Timer`, `CoverWidget` and `CoverActivity` (front screen widget and full page), `Store` (settings), `Logic` (sums, search, commands).
- Install it with Obtainium and Shizuku. Play Protect blocks an app that reads notifications when it is installed from a plain download.
- `Work.kt` there holds unit conversion, plate weight and reading times. `Steel.kt` holds steel sections, tapping drills and bolts. `answers/` has the cases and tables that the apps are tested against, and where the numbers come from. `Shell.kt` holds the Shizuku commands.
- `Sides.kt` there holds the two side panels: notes and tasks on the left, widgets on the right. The three middle buttons under the prompt run any command (`button 2 <command>`), and so do four on the front screen's full page (`front 2 <command>`).
- `Pages.kt` there is the last box on the home screen, which holds favourites, Anki or both, and swipes between them. `Anki.kt` shows and grades the current card of a deck through AnkiDroid's own interface. In laptop mode it has the card above the fold and the keys below it. AnkiDroid gives out only the names of pictures and sounds, so they are read through Shizuku, or directly from an old style `AnkiDroid` folder with All files access.
- `Notebook.kt` there holds notes and tasks, each with an id and the time it last changed, so that copies from two devices can be joined. `Repeat.kt` works out when a repeating task is due next, and reads targets such as `gym, 5 times a week`, and `Past` in it reads the day in `did gym yesterday`, which marks a task that was forgotten, `Streak.kt` how many times in a row it was done and what is in the weekly review, and `Timer.kt` rings for tasks with a time. `Check.kt` is the notification every morning to check the task list, which stays until it is marked as checked. `Sync.kt` keeps them in step with one JSON file the user picks, such as in a cloud drive, and checks it on coming home and about once an hour. `notes-format/` has the rules of that file, which other apps share. The launcher itself never goes online.
- `Watch.kt` there is the phone's side of CLI Watch, below. It is off until a Pebble app is picked under options > watch.
- `palace` opens a 3D wireframe world to walk through, where things you want to remember stand in rooms you dig. It also opens by holding the `>` of the prompt. Holding a thing to a place is the memory palace method.
  - `PalaceActivity.kt` is its screen and commands, `PalaceView.kt` draws it and handles walking, `PalaceShapes.kt` has the things as lines, and `PalacePlan.kt` has the rooms and doors and what is saved. `Fall.kt` is the way in, through the prompt.
  - The bench holds the open tasks and the garden grows a plant for each streak, both from `Notebook.kt`.
  - `Folders.kt` turns the phone's folders into a street of buildings. It only looks at names, and needs All files access.
  - `PalaceFile.kt` keeps the palace on the phone, and in a file of its own that the user picks. That file is written after the palace is left, and never over a palace it doesn't know. It isn't part of `notes-format/`.
- `dict <word>` opens CLI Dictionary, or says where to get it.
- `Gear.kt` there reads the batteries of connected Bluetooth devices. `Backup.kt` saves the settings to a file and checks one before using it. Routines (`routine <word> = <command>, <command>`), lists (`list <word> = <task>, <task>`) and replies to notifications are in `MainActivity`, and `Booking` in `Work.kt` reads the day and time of `event`.
- `Beyond.kt` there holds what shows outside the launcher: the prompt over other apps (as the digital assistant), four pull-down tiles (`tile 1 <command>`), the text menu and share targets, the live wallpaper and the screen saver. Text from other apps is kept or read for sizes and dates, never run. Text shared as a task gets its due time from the words.
- `Faults.kt` there writes down crashes for the `log` command. They stay on the phone.
- `Extras.kt` there holds the background picture and music controls.
- `design/mockup.html`: the design it was built from. Earlier versions are in the git history.
- `./release.sh 1.0.1 "What changed"`: build, commit and tag, once GitHub has tested the code or is testing it. `tools/tested.sh` finds that out, and GitHub uses it too, so the same code is only tested once.
- Version numbers go up by 0.1 for new features and by 0.0.1 for fixes. `release.sh` refuses anything else.
- `./undo.sh 1.1.0 1.2.1`: release the code of 1.1.0 again as 1.2.1.
- To publish: push `main`, then in GitHub open Actions > Release > Run workflow. It needs the `SIGNING_KEY` secret, which is `tar cz release.jks signing.properties | base64 -w0`.

Android won't install a lower build number over a higher one, or an APK signed with a different key. So an undo is a new build, the number in `BUILD` only goes up, and the signing key (`release.jks` and `signing.properties`, never committed) must be kept safe.

To restore from the backup: `git clone cli-launcher-history.bundle cli-launcher`, then put the two signing files in it.

Building needs JDK 21, Gradle 8.14 and the Android SDK (platform 36). Tests need no phone: `gradle testFullDebugUnitTest` saves pictures to `app/build/shots`. GitHub runs them on every push, and also uses the app on a virtual phone (`phone/test.py`), with a pretend Pebble app (`phone/pebble`) for CLI Watch.

## CLI Watch

`watch/` is an app for the Pebble Time 2, written in C: today's tasks to tick, the timer, a few commands you choose, and `speak`, which also works while the phone is locked. The Pebble app turns the speech into text, and `Speech.kt` in the launcher reads it. By voice it adds tasks and notes, sets the timer, torch and music, works out sums, sizes and steel, and ticks a task once you have picked which. `call Sam` and `text Sam I'm on my way` work too, once allowed under options > watch: `People.kt` finds the contact, you pick the person on the watch, and only then is anyone called or texted. Emergency numbers are refused, as Android leaves those to the phone's own dialler. Anything else is offered as a task or note. It never deletes or changes a setting. It talks to the launcher through the Pebble app on the phone, as `watch/messages.md` says, and never goes online. Its version is in `watch/package.json`.

- `src/c/main.c` there is the app, and `lines.c` reads what the launcher sends.
- `watch/test/run.sh` builds and tests it on Pebble's emulator, and saves pictures to `watch/build/shots`. GitHub does the same (`watch.yml`) when something in `watch/` changes.
- Each release of the launcher has the watch app as a second file, `cli-watch-0.2.0.pbw`. Open it on the phone with the Pebble app.

### CLI Face

`watch/face/` is a watch face for the same watch: the time and the date in named boxes, with three panels above and three below. What they show is chosen on its settings page in the Pebble app: weather, what the watch counts, its battery, the moon and more. The colours, 12 or 24 hours, the colour of the watch's light and a picture of your own behind it all, in green or colour and as bright as you like, are chosen there too. The picture stays on the phone and the watch. It needs nothing from the launcher.

The weather is what is expected in the coming hour, for a town typed in on that page or for where the phone is. It comes from [Open-Meteo](https://open-meteo.com/) (CC BY 4.0) through the phone. The phone's location is only asked for if that is ticked, is sent to a tenth of a degree (about 11 km), and isn't kept. Without either, or without a weather panel, the face doesn't go online.

- `src/c/main.c` there draws it, and `text.c` makes the words.
- `src/pkjs/` is the phone's side: `page.js` is the settings page, `weather.js` gets the weather, and `index.js` tells the watch. Each panel has a letter, which `main.c` and `page.js` share.
- `watch/face/test/run.sh` builds and tests it with made-up weather (just over a minute). `WEATHER=real node watch/face/test/settings.js` asks the real service. Each release of the launcher has the face as a third file, `cli-face-<version>.pbw`, which opens with the Pebble app too.

## Licence

The code here is under the MIT licence, see `LICENSE.md`. Other people's parts keep their own, and the launcher shows those of its own parts under options > licences:

- The Hack font, also inside `design/mockup.html`: MIT and the Bitstream Vera licence, see `licences/Hack.md`.
- The Japanese letters in CLI Watch, from DotGothic16: SIL Open Font License, see `watch/licences/DotGothic16.md`.
- Shizuku's library: MIT, see `licences/MIT.md`.
- PebbleKit 2 and Kermit, for the watch, Android's `androidx` libraries, Kotlin's and the Gradle wrapper: Apache 2.0, see `licences/Apache-2.0.md`.
