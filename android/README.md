# BRICKS! for Android

A native Kotlin + Jetpack Compose port of the iPhone app. It plays exactly like it — same
rules, same scoring, same pieces, gifts, combos, milestones and power-ups — and looks like
it: the pastel palette and bricks from `Theme.swift`, a rounded face, light and dark mode,
and the same two layouts (stacked when taller than wide, board on the left with the tray
and power-ups in a column when wider).

Package `ca.wilsonlam.bricks`, min SDK 26, compile and target SDK 36. It ships through two
channels, Google Play and GitHub releases, built as two flavors of the same app (see
[Two channels](#two-channels-and-required-updates)).

## Building

You need JDK 17 and the Android SDK (platform 36, build-tools 36, to match the compile
SDK above). On this Mac:

```bash
# Once, if neither is installed: brew install openjdk@17 && brew install --cask android-commandlinetools
# then: sdkmanager "platforms;android-36" "build-tools;36.0.0" "platform-tools"
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools   # or put sdk.dir in local.properties
cd android
./gradlew assemblePlayDebug    # app/build/outputs/apk/play/debug/app-play-debug.apk
./gradlew assembleGithubDebug  # app/build/outputs/apk/github/debug/app-github-debug.apk
./gradlew test                 # the JVM tests, for every flavor and build type
```

Release builds are minified, and signed with the upload key when `android/tools/play.sh`
passes it in (below); without it they're unsigned. `play.sh bundle` builds the Google Play
bundle (`bundlePlayRelease`) and `play.sh github` the GitHub APK (`assembleGithubRelease`).

## Running it

```bash
adb install -r app/build/outputs/apk/play/debug/app-play-debug.apk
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
| `update` | `required` shows the update screen without checking (iOS's `-updateRequired`) |

A seeded board stays off Saved Games.

To try another language without changing the device's: `adb shell cmd locale
set-app-locales ca.wilsonlam.bricks --locales ar` (and `--locales ""` to go back).

## Tests

`app/src/test` ports the rule checks in `tests/main.swift` to JUnit, achievements and
stats included: the piece set and
rotation, placement and scoring (including the 1.5× multi-line rule and its rounding),
dealing that never hands out three dead pieces, gifts and their expiry, every power-up,
the bomb's aim-then-confirm, undo handing back the very pieces that were dealt, milestones,
combos and the rainbow/single-colour repaint, old saves in the retired Christmas colours,
drag targeting with Float pieces and the
settling near the bottom edge, saving and resuming, the events the model reports, the
sound files and the synthesised milestone tone; required updates (the version comparison,
reading GitHub's releases list and picking the newest `android-` release, the day's grace,
Google Play's staleness and priority rule, and every failure letting the player in); and
for Play Games, every event's effect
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
| `ui/Logo.kt` | the title, which lights up where it's touched — LogoView.swift |
| `ui/SettingsSheet.kt`, `HowToPlay.kt`, `GameOver.kt` | the gear sheet, the rules pager, the game-over card |
| `ui/HowToPlayScene.kt` | the pictures in the rules, posed and drawn by the game's own board and tray — HowToPlayScene.swift |
| `Effects.kt` | sounds (SoundPool, AudioTrack) and haptics |
| `game/Achievements.kt` | the Play Games catalog, `PlayerStats` and its rules — Achievements.swift |
| `game/PlayerProgress.kt` | stats from the game's events, reporting achievements and leaderboards — PlayerProgress in GameCenter.swift |
| `game/CloudSync.kt` | the Saved Games snapshot and its merge rules — GameSync.swift |
| `PlayGames.kt`, `GameIds.kt`, `ui/PlayGamesUi.kt` | the Play Games SDK, the ids in games-ids.xml, the buttons |
| `Settings.kt`, `BricksApp.kt`, `MainActivity.kt` | preferences, wiring, edge-to-edge |
| `update/`, `ChannelUpdates.kt`, `ui/UpdateRequired.kt` | required updates: the rules, GitHub's releases list, the update screen — UpdateCheck.swift, AppVersion.swift |
| `src/play/…/PlayUpdates.kt`, `src/github/…/GitHubUpdates.kt` | each channel's updates: Play's In-App Updates, and GitHub's self-update |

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

## Worldwide board

A high-score board shared with every BRICKS! player — iPhone, iPad, Mac, Apple TV,
Vision Pro, Apple Watch and Android — next to Play Games' own leaderboards. The server is
the leaderboard Worker in `leaderboard/` (its README has the API); the client is
`game/Worldwide.kt` (plain Kotlin, tested on the JVM), `WorldwideAndroid.kt` (the network
and threads) and `ui/WorldwideSheet.kt`.

- **Who's on it.** A score that can go to Play Games can go on the board: a player signed
  in to Play Games is on it, under their Play Games name, with no nickname to pick and
  nothing to join or leave. Whenever Play Games says the player is signed in (launch,
  coming back, the sign-in button) the app asks Play Games for a one-time server auth code
  (`requestServerSideAccess`, for the Web client ID in `res/values/play_games_server.xml`)
  and sends it to `POST /v1/players`; the server swaps it for the Play Games player ID and
  name and answers with the board's player ID and nickname. Once per run, so a changed
  Play Games name shows up on the next launch. The player ID is the player's credential:
  never shown or logged.
- **Signed out**, the board can still be read, with a Sign in to Play Games button, and
  nothing is sent or kept for it. With Play Games off (placeholder `games-ids.xml`) or the
  client ID still `REPLACE_…`, the board is read-only. Both flavors use Play Games alike.
- **From the nickname board.** 1.2.1 and earlier joined with a nickname. That player ID is
  sent with the first sign-in, and the server carries the entry and its scores over to the
  Play Games account.
- **Each game.** `GameModel` counts what the server checks, in `RunStats` inside the saved
  game: every placement (undone ones too), every line, active play time (the gap between
  actions, a break counting as two minutes at most) and a game id made at new game. A game
  goes to the board once, at game over or when abandoned for a new one with moves made,
  and only if the player is signed in to Play Games then. A game saved by 1.1.2 or earlier
  has no counters and is never sent.
- **Offline.** Finished games queue in preferences, each marked with the player it was
  played as, and go on launch, resume and the next game. A game kept for one player is
  never sent as another (a different Play Games account signed in): it is dropped. 409
  (already there) counts as sent; 403 `signin_required` signs in again (offering the
  player ID) and tries once more; 404 (the player is gone) forgets the player and signs in
  afresh. A sign-in refused (401 or 400) waits for the next launch, and the board says so.
- The Android-only strings are in `res/values*/strings_worldwide.xml`, hand-written in all
  34 languages; `android-strings.py` leaves them alone.
- The main manifest asks for `INTERNET` (the Play build had none before), for the board.

**Server client ID.** `play_games_server_client_id` in `res/values/play_games_server.xml`
must be a **Web application** OAuth client in the Play Games Cloud project (`regal-eon-175508`,
project number `1017526365047`), added in Play Console › Play Games Services › Configuration
› Credentials as a "Game server" credential. The Worker exchanges the auth codes with that
client's secret.

## Switching the GitHub copy to Google Play

The GitHub copy is signed with the upload key, Google Play's with Play's key, so Google Play
can't update over it. Once BRICKS! is public on Google Play, every GitHub copy stops with a
plain screen: "BRICKS! is now on Google Play. To keep playing, switch to the Google Play
version." and two numbered steps, each a button — **1. Uninstall this copy** (opens BRICKS!'s
Google Play page and, on top of it, the system's uninstall prompt, so the player lands on
Install), **2. Get it on Google Play** (the Play Store app, or the page in a browser) —
and a line about their progress: with Play Games it comes back through Saved Games
(and the worldwide board knows them by their Play Games account); without, it starts over.

It switches on without an app update, when both are true (`update/PlayMove.kt`):

1. **Wilson's switch:** a published GitHub release tagged `android-play` exists on
   HaddadD/bricks. Create it once the Production release is live for everyone:
   `gh release create android-play -R HaddadD/bricks --title "BRICKS! is on Google Play" --notes "https://play.google.com/store/apps/details?id=ca.wilsonlam.bricks"`.
   Delete it (`gh release delete android-play -R HaddadD/bricks --cleanup-tag`) to switch it off.
2. **The public page answers:** https://play.google.com/store/apps/details?id=ca.wilsonlam.bricks
   returns 200 and is BRICKS!'s. While the app is only in closed testing it returns 404,
   so nobody is sent to a page that isn't there.

Anything else (offline, rate limited, a captive portal) lets the player in. It is checked
with the update check, on launch and resume, at most hourly. Google Play copies never
check. To see the screen in a debug build: `--es update play`.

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

## Two channels and required updates

BRICKS! for Android ships two ways, built as two product flavors (dimension `channel`) of
the same app. Both have the application id `ca.wilsonlam.bricks`, so a GitHub copy keeps
its game when switching; their signing keys differ anyway (Google Play re-signs its copy),
so switching means uninstalling first. `BuildConfig.CHANNEL` is `"play"` or `"github"`.

| | play | github |
|---|---|---|
| Where | Google Play | The APK attached to a GitHub release on HaddadD/bricks, tagged `android-<version>` (marked pre-release) |
| Build | `play.sh bundle` / `publish` (`bundlePlayRelease`) | `play.sh github` (`assembleGithubRelease`), then attach `BRICKS-<version>.apk` to the release by hand |
| Updates from | Google Play only | GitHub releases, installing itself |
| Extra permissions | None | `INTERNET`, `REQUEST_INSTALL_PACKAGES` (only in `src/github/AndroidManifest.xml`: Google Play restricts it, and the Play build must never carry it) |

Both follow UpdateCheck.swift's rule: when this copy is older than the newest version on
its own channel, and that version has been out for a day, an update screen covers the
game until the player updates. The game stays saved underneath. The screen uses the iOS
words ("Version 1.2 is out", "Update to keep playing. Your game and best score are
saved.", Update); what only Android needs (progress, the install permission, the fallback
links) is in `res/values*/strings_update.xml`, hand-written in all 34 languages. Debug
builds never check. Anything that fails lets the player in.

**Google Play** uses Play's In-App Updates (`app-update-ktx`). On launch and on resume, at
most hourly, it asks Play for the update info. Play doesn't give a release date, so the
day's grace is `clientVersionStalenessDays >= 1` (how long this device has known about
the update); an update released with in-app update priority 4 or 5 is required at once.
A required update starts Play's own full-screen immediate update. If the player backs out
of it, or it fails, the app's update screen comes up, with Update to start Play's again
and "Open Google Play" for the store page. An update Play was already installing
(`DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS`) is picked up again on resume. Only a copy
Google Play installed asks: a sideloaded one, or one Play doesn't count as owned, skips
it. Priority is set per release through the Play Developer API (`inAppUpdatePriority`);
Gradle Play Publisher's `play { updatePriority.set(…) }` sets it.

**GitHub** reads `api.github.com/repos/HaddadD/bricks/releases` on launch and on resume,
at most hourly, unauthenticated, with a 10-second timeout. It takes the newest release
tagged `android-<version>` that isn't a draft (other platforms' tags, like `mac-1.7.2`,
are ignored), compares the version with `BuildConfig.VERSION_NAME`, and counts the day
from `published_at`. A release without an `.apk` can't be installed, so it lets the
player in. Update downloads the APK into the cache, checks it is `ca.wilsonlam.bricks`
with a higher version code, and hands it to `PackageInstaller`, which asks the player to
confirm. Until the player allows BRICKS! to install apps, Update explains why and opens
Settings › Install unknown apps for it; coming back carries on. If anything fails the
screen says so, and offers the release page to download it by hand. Once installed,
Android closes the app; the player opens it again on the new version.

To release on GitHub: bump the version, run `play.sh github`, and attach
`app/build/outputs/apk/github/release/BRICKS-<version>.apk` to a release tagged
`android-<version>` (the APK must be signed with the upload key, as every GitHub copy
is, or it can't install over one).

**Trying it.** A release that came out in the last day isn't required yet, so build a copy
that thinks it's older and skips the day (nothing to commit; these are Gradle
properties), with the upload key in the environment as `play.sh` sets it:

```bash
./gradlew assembleGithubRelease -Pbricks.testVersionName=1.1.0 -Pbricks.testVersionCode=3 -Pbricks.updateGraceHours=0
adb uninstall ca.wilsonlam.bricks   # Android won't install a lower version code over a higher one
adb install app/build/outputs/apk/github/release/app-github-release.apk
```

It shows "Version 1.1.1 is out"; Update downloads the release's APK and brings up the
system's "Update this app?". The version code has to be overridden too: the download is
only installed if its version code is higher. `adb logcat -s GitHubUpdates PlayUpdates`
shows each check. For Play, internal app sharing or an internal testing track is the way
to try a real update; Google's `FakeAppUpdateManager` can stand in for Play in tests.

## Not in v1

The widget, the Apple Watch handoff, Game Center challenges and
activities (Play Games has neither), and Sensory enhancement (removed from the game on
purpose; it is not coming back). The Double Delivery, On Your Wrist and Direct Hit
achievements are gone too.

## Google Play

`android/tools/play.sh` builds and uploads the play flavor, using the Gradle Play Publisher
plugin, which is switched off for the github flavor (`playConfigs` in
`app/build.gradle.kts`), so nothing GitHub's can reach Google Play. Store text, release
notes and graphics are in `app/src/main/play/` (English, Simplified Chinese as zh-CN,
Traditional Chinese as zh-TW and zh-HK).

| Command | What it does |
|---|---|
| `android/tools/play.sh bundle` | Signed `.aab` of the play flavor (`app/build/outputs/bundle/playRelease/app-play-release.aab`) for a manual upload in Play Console |
| `android/tools/play.sh listing` | Pushes the store text and graphics (`publishPlayReleaseListing`) |
| `android/tools/play.sh publish` | Uploads the `.aab` to Closed testing as a draft (`publishPlayReleaseBundle`) |
| `android/tools/play.sh publish --roll-out` | The same, sent to testers straight away |
| `android/tools/play.sh promote` | Copies the latest Closed testing release to Production, as a draft (`promotePlayReleaseArtifact`) |
| `android/tools/play.sh github` | Signed APK of the github flavor, `BRICKS-<version>.apk`, for a GitHub release (nothing is uploaded) |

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
