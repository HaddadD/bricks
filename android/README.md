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
| `seed` | `demo` (a representative board), `gameover` (with five achievements earned), `combo:<n>`, `celebrate:<0-6>`, `toast`, `bomb` (aimed), `rotate` (armed) |
| `dark`, `float` | `true` / `false` — sets the setting |
| `settings` | `true` opens the settings sheet |
| `playgames` | `preview` shows the signed-in Play Games buttons without signing in (iOS's `-gameCenterPreview`); `signedout` shows the sign-in ones |

A seeded board stays off Saved Games.

To try another language without changing the device's: `adb shell cmd locale
set-app-locales ca.wilsonlam.bricks --locales ar` (and `--locales ""` to go back).

## Tests

`app/src/test` ports the rule checks in `tests/main.swift` to JUnit, achievements and
stats included: the piece set and
rotation, placement and scoring (including the 1.5× multi-line rule and its rounding),
dealing that never hands out three dead pieces, gifts and their expiry, every power-up,
the bomb's aim-then-confirm, undo handing back the very pieces that were dealt, milestones,
combos and the rainbow/single-colour repaint, drag targeting with Float pieces and the
settling near the bottom edge, saving and resuming, the events the model reports, the
sound files and the synthesised milestone tone; and for Play Games, every event's effect
on the stats and each achievement's progress, the incremental step counts, what gets
reported and when, the Saved Games merge rules (a reinstall included), and the placeholder
ids switching it all off. Each test method runs a batch of labelled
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
| `game/Achievements.kt` | the Play Games catalog, `PlayerStats` and its rules — Achievements.swift |
| `game/PlayerProgress.kt` | stats from the game's events, reporting achievements and leaderboards — PlayerProgress in GameCenter.swift |
| `game/CloudSync.kt` | the Saved Games snapshot and its merge rules — GameSync.swift |
| `PlayGames.kt`, `GameIds.kt`, `ui/PlayGamesUi.kt` | the Play Games SDK, the ids in games-ids.xml, the buttons |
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

## Google Play Games

Play Games Services v2 (`play-services-games-v2`) stands in for Game Center, and its Saved
Games for iCloud.

**What's wired up**
- **Sign-in.** v2 signs a player in by itself at launch if they've used Play Games
  before; nobody is prompted. `BricksApp` starts the SDK (its own auto-start provider is
  removed in the manifest), and `MainActivity` checks sign-in on every resume.
- **Achievements.** `game/Achievements.kt` ports the catalog and `PlayerStats` from
  Achievements.swift. Anything measured against a count (score, lines, pieces, games,
  days, gifts, streaks, celebration colours) is an incremental achievement, reported with
  `setSteps`; one-offs are standard achievements, reported with `unlock`. Reports are
  batched (half a second after the last event), only progress is sent, and everything is
  sent again after signing in, as GameCenter.swift does on authenticating. Stats are kept
  signed out and go up at sign-in.
- **Leaderboards.** Submitted when iOS submits: game over, a new game (the abandoned one's
  score), and going to the background.
- **Saved Games.** One snapshot, `bricks-save`, holds the game in progress and when it was
  saved, the best score, the stats and the settings. It's read on launch and on resume,
  and written a few seconds after moves, on game over and on going to the background,
  always by reading it first and merging. Whichever game was saved last wins, the best
  score is the best of both, and stats keep the larger of every counter (sets joined).
  Conflicts are resolved by the same rule. Signed out or offline, the local save is the
  source of truth and goes up at the next sync.
- **Reinstalling.** A fresh install has no game of its own, which counts as older than any
  saved game: the first read after sign-in adopts the snapshot whole (game, power-ups,
  best score, stats and settings), even if a piece went down before sign-in finished.
  Until that read has happened nothing is written. Auto Backup is the fallback for
  players who don't use Play Games (below).
- **Screens.** Signed in, a trophy in the header opens a menu of Achievements and
  Leaderboards, and the game-over card lists the achievements earned this game with
  Leaderboards and Achievements buttons under Play again. Signed out, both places offer
  "Sign in to Play Games". The two Android-only strings are in
  `res/values*/strings_playgames.xml`, hand-written in all 34 languages; everything else
  comes from the shared catalog.

**iOS ↔ Android**

| iOS | Android |
|---|---|
| Game Center sign-in sheet | v2 automatic sign-in; a "Sign in to Play Games" button when signed out |
| Trophy → Game Center dashboard | Trophy → menu: Achievements, Leaderboards |
| 49 achievements | 44: the five "Play on iPhone/iPad/Mac/Apple TV/Vision Pro" ones can't be earned here |
| Achievement percent | Incremental steps (`setSteps`) or `unlock` |
| High Score, Today's Best, This Week | High Score, with Play Games' daily and weekly tabs standing in for the other two |
| Most Lines in a Game, Biggest Move, Lifetime Lines | The same |
| Challenges, the Games app activity | None: Play Games has neither |
| iCloud key-value store (+ Watch handoff) | Saved Games snapshot |

**Setting up the ids.** `res/values/games-ids.xml` ships with `REPLACE_ME` placeholders.
While `game_services_project_id` isn't a number, the app never starts the SDK or calls
anything, and plays offline exactly as before. To switch it on:
1. In Play Console, create the Play Games Services project for BRICKS!, link the OAuth
   credentials (an Android client for `ca.wilsonlam.bricks` with the Play app signing
   key's SHA-1, and another with the upload key's), and turn on Saved Games.
2. Create the achievements and leaderboards from `android/play-games/catalog.json`: name,
   description (`goal`), points, hidden or not, and incremental with its steps. The
   leaderboards are all "larger is better", numeric. Icons can come from the iOS badge
   artwork (`appstore/tools/gamecenter.swift`).
3. Play Console's "Get resources" gives an XML of every id. Copy each value into
   `games-ids.xml` under the matching name (`achievement_<Game Center id after
   "ca.wilsonlam.bricks.", dots as underscores>`, `leaderboard_high_score` and so on),
   and the project id into `game_services_project_id`. Keep the names: the code refers
   to them. A test checks the file still has exactly the names the catalog needs.
4. Publish the Play Games configuration (testers can use it before that).

`AchievementsTest` keeps `catalog.json` in step with the code; after changing the catalog,
`BRICKS_WRITE_CATALOG=1 ./gradlew test` rewrites it.

## Auto Backup

For players who don't use Play Games, Android's Auto Backup carries the same things over
a reinstall: `res/xml/data_extraction_rules.xml` (Android 12 and later) and
`res/xml/backup_rules.xml` (8 to 11) back up only the `bricks` preferences file, which
holds the game in progress and its power-ups, the best score, the stats and the settings.
The `playgames` file (what Play Games has been sent, and whether this install has read
Saved Games) is left out on purpose: it belongs to the account, not the player's progress.

Auto Backup only restores when the app is reinstalled from Google Play on a device signed
in to the same Google account, with backup switched on, and backups happen at the
system's convenience (roughly daily, on Wi-Fi, while charging). Saved Games is the
reliable path. To try it on an emulator:

```bash
adb shell bmgr enable true
adb shell bmgr transport com.android.localtransport/.LocalTransport
adb shell bmgr backupnow ca.wilsonlam.bricks
adb uninstall ca.wilsonlam.bricks
adb install app/build/outputs/apk/debug/app-debug.apk   # restores on install
```

## Not in v1

The widget, the Apple Watch handoff, the in-app update check, Game Center challenges and
activities (Play Games has neither), and Sensory enhancement (removed from the game on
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
