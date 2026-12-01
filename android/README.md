# BRICKS! for Android

A native Kotlin + Jetpack Compose port of the iPhone app. It plays exactly like it — same
rules, same scoring, same pieces, gifts, combos, milestones and power-ups — and looks like
it: the pastel palette and bricks from `Theme.swift`, a rounded face, light and dark mode,
and the same two layouts (stacked when taller than wide, board on the left with the tray
and power-ups in a column when wider).

Package `ca.wilsonlam.bricks`, min SDK 26, compile and target SDK 35.

## Building

You need JDK 17 and the Android SDK (platform 35, build-tools 35). On this Mac:

```bash
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools   # or put sdk.dir in local.properties
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew test                 # the JVM rule tests
```

`./gradlew assembleRelease` builds an unsigned, minified release APK; signing for Google
Play isn't set up yet.

## Running it

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n ca.wilsonlam.bricks/.MainActivity
```

Any emulator works; a Pixel phone image (`system-images;android-35;google_apis;arm64-v8a`)
and a Pixel Tablet were used for checking. Phones are held in portrait, as the iPhone app
is; tablets turn any way and switch to the wide layout in landscape.

Debug builds take launch extras, the Android side of the iPhone app's DEBUG launch
arguments, for looking at a state without playing to it:

```bash
adb shell am start -n ca.wilsonlam.bricks/.MainActivity --es seed demo
```

| extra | values |
|---|---|
| `seed` | `demo` (a representative board), `gameover`, `combo:<n>`, `celebrate:<0-6>`, `toast`, `bomb` (aimed), `rotate` (armed) |
| `dark`, `float` | `true` / `false` — sets the setting |
| `settings` | `true` opens the settings sheet |

To try another language without changing the device's: `adb shell cmd locale
set-app-locales ca.wilsonlam.bricks --locales ar` (and `--locales ""` to go back).

## Tests

`app/src/test` ports the rule checks in `tests/main.swift` to JUnit: the piece set and
rotation, placement and scoring (including the 1.5× multi-line rule and its rounding),
dealing that never hands out three dead pieces, gifts and their expiry, every power-up,
the bomb's aim-then-confirm, undo handing back the very pieces that were dealt, milestones,
combos and the rainbow/single-colour repaint, drag targeting with Float pieces and the
settling near the bottom edge, saving and resuming, the events the model reports, the
sound files and the synthesised milestone tone. Each test method runs a batch of labelled
checks like the Swift ones and reports every failing label together; the total is written
to `app/build/check-count.txt`.

The game logic in `app/src/main/java/ca/wilsonlam/bricks/game` is plain Kotlin with no
Android in it. The store, the clock, the random source and the sounds are handed in, so
the tests drive it on the JVM with a virtual clock instead of waiting for animations.

## Strings

`BRICKS/Localizable.xcstrings` stays the single source of truth for all 34 languages.
After changing it, regenerate the Android resources from the top of the repo and commit
what changes:

```bash
appstore/tools/android-strings.py
```

It writes `app/src/main/res/values*/strings.xml` and `res/xml/locales_config.xml` (the
per-app language list in Android 13's settings). Resource names come from the English
text (`best %lld` → `best_x`), Swift specifiers become Java ones (`%lld` → `%d`,
`%@` → `%s`, positional when a string has two), and the qualifiers follow Android's
rules (`zh-Hans` → `values-b+zh+Hans`, `pt-BR` → `values-pt-rBR`, `he` → `values-iw`,
`id` → `values-in`). Running it twice changes nothing.

Arabic and Hebrew mirror the chrome — the header, the combo badge, the settings rows —
while the board, the tray, the dragged piece and the power-up bar stay left-to-right, as
on iOS.

## Layout of the code

| | |
|---|---|
| `game/GameModel.kt` | board, scoring, clears, gifts, power-ups, combos, milestones, saving — GameModel.swift |
| `game/Piece.kt` | the 19 shapes, rotation and families — Piece.swift |
| `game/DragTargeting.kt` | finger → board cell, and the Float pieces lift — DragTargeting.swift |
| `game/Ghost.kt`, `Palette.kt`, `PowerUp.kt`, `Tone.kt` | the drop preview, the palette indexes, power-ups, the milestone fanfare |
| `ui/GameScreen.kt` | layout, header, score, combo badge, banners, dragging — GameView.swift |
| `ui/Board.kt`, `Tray.kt`, `PowerUpBar.kt`, `Brick.kt` | the board, the tray, the chips, the brick |
| `ui/SettingsSheet.kt`, `HowToPlay.kt`, `GameOver.kt` | the gear sheet, the rules pager, the game-over card |
| `Effects.kt` | sounds (SoundPool, AudioTrack) and haptics |
| `Settings.kt`, `BricksApp.kt`, `MainActivity.kt` | preferences, wiring, edge-to-edge |

## How it differs from iOS

- **Font.** SF Rounded isn't available on Android, so the app ships Nunito (SIL Open Font
  License, `FONT-LICENSE.txt`), the closest rounded sans. Scripts Nunito doesn't cover
  fall back to the system font.
- **Icons.** SF Symbols become Material icons, with the hammer and the bomb's starburst
  drawn by hand.
- **Sound.** Clips play through SoundPool and the fanfare through AudioTrack. Neither asks
  for audio focus, so the game mixes with whatever the player is listening to, as the
  iPhone app's ambient session does. There's no ring/silent switch; the media volume
  applies.
- **Back** disarms an armed power-up before it leaves the game.
- **New game** is Settings › Reset game, with the same "Start a new game?" confirmation,
  and Play again on the game-over card, as on iPhone.
- Text sizes are fixed rather than following the system font size, as the iPhone app's
  are, so a large font can't push the board off the screen.

## Not in v1

Game Center / Play Games (achievements, leaderboards), iCloud sync, the widget, the Apple
Watch handoff, the in-app update check, and Sensory enhancement (removed from the game on
purpose; it is not coming back). The Double Delivery, On Your Wrist and Direct Hit
achievements are gone too.

## Google Play

`android/tools/play.sh` builds and uploads, using the Gradle Play Publisher plugin. Store
text, release notes and graphics are in `app/src/main/play/` (English, Simplified Chinese
as zh-CN, Traditional Chinese as zh-TW and zh-HK).

| Command | What it does |
|---|---|
| `android/tools/play.sh bundle` | Signed `.aab` for a manual upload in Play Console |
| `android/tools/play.sh listing` | Pushes the store text and graphics |
| `android/tools/play.sh publish` | Uploads the `.aab` and listing to Closed testing as a draft |
| `android/tools/play.sh publish --roll-out` | The same, sent to testers straight away |
| `android/tools/play.sh promote` | Copies the latest Closed testing release to Production, as a draft |

Secrets stay out of the repo:
- **Upload key:** `~/.keys/bricks-upload.jks` (alias `upload`), with its password in the
  macOS Keychain as `bricks-android-upload`. Google Play holds the app signing key. Back
  the upload key up: if it's lost, Play Console can reset it, but only after a request.
- **Service account:** a Google Cloud service account with the Google Play Android
  Developer API enabled, invited in Play Console › Users and permissions with release and
  store presence permissions for BRICKS!. Its JSON key goes in `~/.keys/play-bricks.json`,
  or set `BRICKS_PLAY_KEY_PATH`.

Bump `versionCode` (and `versionName` when it changes) in `app/build.gradle.kts` for every
upload. Google Play refuses a version code it has seen before.

Things only the Play Console website can do:
- create the app
- upload the very first bundle (the API can't until a package name is tied to the app)
- the content rating and target audience questionnaires

A personal developer account must also run a Closed test with at least 12 testers, opted in
for 14 days, before it can apply for Production.
