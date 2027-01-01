# Publishing BRICKS! to the App Store

BRICKS! is made by Daniel Haddad and published under **Wilson Lam**'s Apple Developer
account. This is the runbook for getting a build from this repo onto the App Store, written
so an agent (or a person) can pick it up cold.

Everything goes through the [`asc` CLI](https://github.com/rorkai/App-Store-Connect-CLI)
(`brew install asc`). Its agent skills (`asc install-skills`) cover each step in more
depth: `asc-release-flow`, `asc-xcode-build`, `asc-metadata-sync`,
`asc-submission-health`, `asc-testflight-orchestration`.

**Shipping a change?** Follow [RELEASE-PLAYBOOK.md](RELEASE-PLAYBOOK.md): every change
goes to TestFlight with `appstore/tools/testflight.sh`, then the user is asked whether to
publish to the App Store too. This file is the reference behind it: accounts, signing,
and how the app was first set up.

## Accounts and identifiers

| | |
|---|---|
| Developer account | Wilson Lam, team ID `76C669ZZ43` (Account Holder: mail@wilsonlam.ca) |
| Bundle ID | `ca.wilsonlam.bricks` (registered, ASC id `ARK93CR9HR`) |
| App Store name | `BRICKS! Block Puzzle` (plain `BRICKS!` is taken by another developer) |
| App ID | `6828698183` — https://appstoreconnect.apple.com/apps/6828698183 |
| SKU | `bricks-ios` |
| iOS version ID | `3efad04d-e98c-4e92-a8c5-5292972b60e8` (created as 1.5, renamed 1.6) |
| Age rating | 4+ (every questionnaire answer none/false) |
| App Privacy | Data Not Collected (published) |
| Content rights | Does not use third-party content |
| Primary locale | en-US |
| Category | Games, subcategories Puzzle and Casual |
| Price | Free, all 175 territories, including China mainland and Hong Kong (see [China mainland and Hong Kong](#china-mainland-and-hong-kong)) |
| Copyright | `2026 Daniel Haddad` |
| Support URL | https://www.wilsonlam.ca/bricks/support.html |
| Privacy policy URL | https://www.wilsonlam.ca/bricks/privacy.html |
| Marketing URL | https://www.wilsonlam.ca/bricks/ |

The original `com.danielhaddad.BRICKS` bundle ID is already taken by another team, which is
why the project now uses `ca.wilsonlam.bricks`. The support, privacy and marketing pages
live in the `SuspectOnTheLam/wilsonlam.ca` repo under `bricks/`, published with its
`deploy.sh` to a Cloudflare Worker (static assets) that serves `wilsonlam.ca` and
`www.wilsonlam.ca`; a push alone publishes nothing.

The project sets `DEVELOPMENT_TEAM = 76C669ZZ43` and
`ITSAppUsesNonExemptEncryption = NO` (the app uses no encryption, so uploads skip the
export-compliance question).

## Authentication

Two separate logins, both stored in the macOS Keychain:

- **API key** (most commands): `asc` profile `bricks`, App Manager role or higher. Check
  with `asc auth status`, which also shows the key ID; the issuer ID is on App Store
  Connect's Integrations page. The `.p8` lives in `~/.keys/` — never commit it, and keep
  key and issuer IDs out of this public repo too.
- **Apple ID web session** (only for things Apple's API can't do: creating the app record
  and the App Privacy declaration). A human has to run this in a real terminal
  (Terminal.app — not Claude Code's `!` prefix, which has no TTY), because it asks for
  the password and a 2FA code:

  ```bash
  asc web auth login --apple-id mail@wilsonlam.ca --provider-id 129695246
  ```

  `129695246` is the Wilson Lam App Store Connect provider. Note that
  `--public-provider-id` is *not* the developer team ID; leave it out. Agents can open the
  window for the human with
  `osascript -e 'tell application "Terminal" to do script "asc web auth login ..."'`.
  Check with `asc web auth status`.

## What's in the repo

| Path | |
|---|---|
| `metadata/app-info/en-US.json` | name, subtitle, privacy policy URL, and the plain-text policy Apple TV shows (`privacyPolicyText`, required once there's a tvOS version) |
| `metadata/version/<version>/en-US.json` | description, keywords, promo text, support and marketing URLs |
| `metadata/privacy.json` | App Privacy declaration for Worldwide: User ID (the Game Center / Play Games player ID), Other User Content (the board name) and Gameplay Content (scores), App Functionality, linked to the player, no tracking. Published 2026-12-11 with 1.8; apply changes with `asc web privacy plan`, then `apply --allow-deletes --confirm` and `publish --confirm` |
| `appstore/screenshots/iphone-6.9/` | 5 screenshots, 1320×2868 (iPhone 6.9″, scales down to every smaller iPhone) |
| `appstore/screenshots/ipad-13/` | 5 screenshots, 2064×2752 (iPad 13″) |
| `appstore/art/` | the generated backdrops the screenshots are built on |
| `appstore/tools/` | the scripts that rebuild the screenshots (below) |

Validate metadata any time with `asc metadata validate --dir ./metadata --output table`.

## First release: one-time setup

### Status (2026-11-25)

**1.6 is live on iPhone/iPad (with Apple Watch), Mac and Vision Pro.** Apple TV 1.6 was
rejected and needs its App Review message read and answered
(`asc web review show --app 6828698183`, with a web session). Build 8 (iOS) is the latest
TestFlight build. Because 1.6 is approved, its build train is closed: the next upload is
1.6.1 or 1.7. `asc status --app 6828698183` always has the current picture.

`asc validate` reports "App Privacy publish state unverified" on every version. That's
expected: it is published, and the public API just can't see that.

### 1.6: every platform, in TestFlight

1.6 adds Mac (native), Apple TV, Vision Pro, Apple Watch and iPhone Duo support (see the
README's Platforms section). It goes to TestFlight first; 1.5 stays the App Store build.

| TestFlight group | Type | Testers |
|---|---|---|
| BRICKS Team | internal (no review) | mail@wilsonlam.ca |
| Friends & Family | external (needs Beta App Review per version) | two invited testers (see App Store Connect) |

The beta description, feedback email and Beta App Review contact are set in App Store
Connect (`asc testflight app-localizations`, `asc testflight review`).

**Xcode for uploads:** App Store Connect only accepts builds from a released Xcode. When
this was written that was 27.1, while the installed Xcode was a newer 27.2 it rejected
("Unsupported SDK or Xcode version"). Keep the accepted release next to the newer one
(`xcodes install 27.1`) and archive with
`DEVELOPER_DIR=/Applications/Xcode-27.1.0.app/Contents/Developer`.

**Per platform:** iPhone/iPad, Mac, Apple TV and Vision Pro are separate archives and
uploads of the `BRICKS` scheme (`-destination 'generic/platform=iOS'`, `…=macOS`,
`…=tvOS`, `…=visionOS`). The Watch app needs no upload of its own: it's embedded in the
iPhone archive. Each platform also needs its version in App Store Connect before it can
go to the App Store (`asc versions create --platform MAC_OS|TV_OS|VISION_OS`), with its
own screenshots.

The 1.6 versions for Mac, Apple TV and Vision Pro exist (release after approval,
build 3 attached). Their listing text is in `metadata/platforms/<mac|tv|vision>/1.6/`:
the iPhone description with each platform's controls in place of the finger and haptics
lines, plus a Game Center section. `asc metadata` has no per-platform layout, so these
were applied with `asc api PATCH /v1/appStoreVersionLocalizations/<id>`. "What's New"
stays empty, as it's each platform's first version. `asc validate --app 6828698183
--version 1.6 --platform MAC_OS|TV_OS|VISION_OS` now only lacks screenshots.

**CarPlay:** the game itself isn't eligible. Apple only allows navigation, audio, video
(parked), messaging and driving-task apps in CarPlay, each behind an entitlement Apple
grants on request, and TestFlight builds need the same entitlement as App Store ones.
Instead, the BRICKS! widget shows there: iOS 27 puts any app's small widgets in CarPlay.

**Widget:** an app extension (`ca.wilsonlam.bricks.homewidget`) embedded in the iPhone/iPad
build. It and the app share the `group.com.danielhaddad.bricks` App Group (App Group ID
`UT3D68C3HW`, created with `asc web app-groups create`); both bundle IDs have the
App Groups capability. Changing an App ID's capabilities invalidates its profiles, so
regenerate them afterwards (`asc profiles list` shows `INVALID`).

**Game Center:** both app IDs (the app and the Watch app) have the Game Center
capability, and the app's Game Center record (detail `d4450439-…`) holds the catalog
from `BRICKS/Achievements.swift`. To add to it, extend the catalog, then:

```bash
swiftc -O -parse-as-library BRICKS/Achievements.swift appstore/tools/gamecenter.swift -o /tmp/gamecenter
/tmp/gamecenter render appstore/gamecenter          # artwork (git-ignored)
/tmp/gamecenter catalog appstore/gamecenter > /tmp/catalog.json
python3 appstore/tools/gamecenter-setup.py /tmp/catalog.json
```

What the API insists on, found the hard way: vendor ids allow only letters, digits,
underscores and periods; recurring leaderboards need `recurrenceDuration` in hours
(`PT24H`, `PT168H`) plus `recurrenceRule` (`FREQ=DAILY;INTERVAL=1` or `…INTERVAL=7`, as
there's no weekly frequency); and `asc`'s `--create-initial-version` fails, so challenge
and activity versions are created separately. Challenge and activity art must be
3840x2160, and each challenge and activity version needs a default image of its own
(`POST /v1/gameCenterChallengeImages` or `…ActivityImages` with a `version` relationship) as
well as one per localization, or App Review won't take it. TestFlight builds use the Game Center
sandbox, where everything works as soon as it's created. For the App Store, the items go
live with the first version that includes them: in App Store Connect, add them to the
version's Game Center section before submitting.

To take an achievement out, remove it from `Achievements.swift` and both
`metadata/gamecenter/*.json`, then archive it:
`asc game-center achievements update --id ID --archived true`. A live achievement can't
be deleted, and its vendor id can never be reused. Archived on 2026-11-28, both of them
live since 1.6: `ca.wilsonlam.bricks.double_gift` (Double Delivery) and
`ca.wilsonlam.bricks.device.watch` (On Your Wrist). Archived on 2026-11-28, while
still in the game's code: `ca.wilsonlam.bricks.direct_hit` (Direct Hit), which can't be
earned in practice.

**iCloud (game sync):** both app IDs have the iCloud capability, and every build shares
one key-value store, `76C669ZZ43.ca.wilsonlam.bricks`
(`com.apple.developer.ubiquity-kvstore-identifier` in `BRICKS.entitlements` and
`GameCenter.entitlements`), which `GameSync` uses to carry the game in progress to every
device on the same iCloud account. The Watch app has a store of its own (see IDs after
the move, below) and gets the game and the Worldwide account from its iPhone instead. Simulator builds without signing have no entitlements, so they
don't sync through iCloud; test it through TestFlight.

The Game Center entitlement is restricted, so Mac debug builds leave it out
(`CODE_SIGN_ENTITLEMENTS[sdk=macosx*]` is empty in Debug); without a registered Mac there's
no development profile to carry it. Test Game Center on a Mac through TestFlight.

### What was run (for reference, or to redo on a new app)

`APP_ID` is `6828698183`, `VERSION_ID` is `3efad04d-e98c-4e92-a8c5-5292972b60e8`.

1. **Create the app record** (web session):

   ```bash
   asc web apps create --name "BRICKS! Block Puzzle" --bundle-id ca.wilsonlam.bricks \
     --sku bricks-ios --primary-locale en-US --platform IOS --auto-rename=false
   ```

   `--auto-rename` defaults to **true**, which would quietly use a suffixed name — keep
   it off. The `--version` flag was ignored and the record started at 1.0, so rename it:
   `asc versions update --version-id VERSION_ID --version 1.5`.

2. **Category, price, availability**:

   ```bash
   asc app-setup categories set --app APP_ID --primary GAMES \
     --primary-subcategory-one GAMES_PUZZLE --primary-subcategory-two GAMES_CASUAL
   asc app-setup pricing set --app APP_ID --free --base-territory USA
   asc pricing availability create --app APP_ID --all-territories --available true \
     --available-in-new-territories true
   ```

   On a new app, availability has to be *created*; `asc app-setup availability edit`
   only works once a record exists.

3. **Age rating** — all none/false (no violence, gambling, user content or web access;
   gifts award random power-ups but nothing is bought, so no loot boxes): 4+.
   `asc age-rating edit --app APP_ID --all-none`

4. **App Privacy** (web session): Data Not Collected.

   ```bash
   asc web privacy plan --app APP_ID --file metadata/privacy.json
   asc web privacy apply --app APP_ID --file metadata/privacy.json
   asc web privacy publish --app APP_ID --confirm
   ```

5. **Content rights**:
   `asc apps update --id APP_ID --content-rights DOES_NOT_USE_THIRD_PARTY_CONTENT`

6. **Metadata and copyright**:

   ```bash
   asc metadata push --app APP_ID --version 1.5 --platform IOS --dir ./metadata --dry-run --output table
   asc metadata push --app APP_ID --version 1.5 --platform IOS --dir ./metadata
   asc versions update --version-id VERSION_ID --copyright "2026 Daniel Haddad"
   ```

   Keep keywords free of words already in the name or subtitle (Apple indexes those
   anyway; `asc validate` warns on overlap) and under 100 characters.

7. **Screenshots** (uploaded in file order; `asc screenshots sizes --all` lists the
   display types):

   ```bash
   asc screenshots upload --app APP_ID --version 1.5 --locale en-US \
     --path appstore/screenshots/iphone-6.9 --device-type IPHONE_67
   asc screenshots upload --app APP_ID --version 1.5 --locale en-US \
     --path appstore/screenshots/ipad-13 --device-type IPAD_PRO_3GEN_129
   ```

   Re-uploading a set needs `--replace --confirm`.

8. **App Review details** (contact for App Review; no sign-in, so no demo account):

   ```bash
   asc review details-create --version-id VERSION_ID --contact-first-name Wilson --contact-last-name Lam \
     --contact-email mail@wilsonlam.ca --contact-phone "<Wilson's phone>" --demo-account-required=false \
     --notes "$(cat metadata/review-notes/ios.txt)"
   ```

   The notes in `metadata/review-notes/<platform>.txt` answer App Review's standard
   "Information Needed" (Guideline 2.1) questions: purpose and audience, how to use it,
   external services, regions and third-party material. Apply them with
   `asc review details-update --id DETAIL_ID --notes "$(cat …)"`. iOS 1.6 was held
   until they were there, along with a screen recording from a physical iPhone that
   starts at launch, uploaded with
   `asc review attachments-upload --review-detail DETAIL_ID --file recording.mov`.
   Keep them true to the build: they name every service the app talks to.

## China mainland and Hong Kong

BRICKS! has been on sale in both since 2026-11-03, because availability is set to every
territory (`asc pricing availability territory-availabilities --app 6828698183` shows
`CHN` and `HKG` as `AVAILABLE`). Both listings are live:
https://apps.apple.com/cn/app/id6828698183 and https://apps.apple.com/hk/app/id6828698183.
Through 1.6 both show the English listing and an English-only app.

- **Language.** From 1.7 the app, its listing and its Game Center text are in Simplified
  Chinese (`zh-Hans`, China mainland) and Traditional Chinese (`zh-Hant`, Hong Kong,
  Macao and Taiwan), alongside English. The app's strings are in
  `BRICKS/Localizable.xcstrings`; the listing in `metadata/app-info/` and each version's
  `<locale>.json`; Game Center text in `metadata/gamecenter/`, applied with
  `appstore/tools/gamecenter-localize.py`. The listing name is `BRICKS! 方块拼图`
  (Simplified) and `BRICKS! 方塊拼圖` (Traditional). Mainland usage counts rows as 行
  and columns as 列; Hong Kong and Taiwan say 列 and 欄, and the Traditional strings follow
  that. Screenshots are still the English ones.
- **China mainland rules.** China requires a game publishing approval number from the
  NPPA for games, and an ICP filing number for apps. Apple collects both in App Store
  Connect (App Information, and the China mainland availability settings) and can pull
  an app from China mainland until they're provided. BRICKS! is free with no in-app
  purchases and is live without either as of 2026-11-26. If App Store Connect or App
  Review asks for one, the realistic answer for a solo developer outside China is to take
  China mainland out of availability; both numbers need a company in China.
  Hong Kong has no such requirements.
- **Services.** Game Center and iCloud work in both. iCloud in China mainland is run by
  a local partner; the key-value store needs no change for that.

## IDs after the move to Daniel's account

The app and `ca.wilsonlam.bricks` moved to Daniel Haddad's team, whose ID stays out of this public repo. Three IDs
stayed behind, so they have new names: the Watch app is `ca.wilsonlam.bricks.watch`, the
widget `ca.wilsonlam.bricks.homewidget`, the App Group `group.com.danielhaddad.bricks`.

**Never change `76C669ZZ43.ca.wilsonlam.bricks` in the entitlements.** It is the original
iCloud key-value store, which Apple moved with the app; any other value cuts players off
from their synced games. The Watch's new ID can't use that store, so it has its own.

**The iPhone build leaves the Watch app out (1.9 build 20).** Apple refuses an update that
changes a live app's Watch ID, and the original `ca.wilsonlam.bricks.watchkitapp` isn't in
Daniel's account. The **BRICKS Watch** target and its code are still here; to ship it
again, get the original ID, set it on the target and revert the commit that took out the
"Embed Watch Content" phase.

The Signing section, `appstore/export/*.plist` and the release scripts still describe
Wilson's team and need moving over before they work on Daniel's Mac.

## Signing

Builds are signed manually with an Apple Distribution certificate whose private key is
in this Mac's login keychain:

| | |
|---|---|
| Certificate | `Z88Z2MBTWF` "Apple Distribution: Wilson Lam (76C669ZZ43)", expires 2027-10-30 |
| Mac installer | "Mac Installer Distribution" (signs the Mac `.pkg`), made by `create-distribution-cert.sh installer` |
| iPhone/iPad and Vision Pro profile | `4F89LA2WYM` "BRICKS ios 1.6 Sync", UUID `f581edf4-96dd-4636-9c8f-09a41bebc654` |
| Widget profile | `W9B49BQ523` "BRICKS Widget App Store", UUID `11987362-c1dd-461a-a089-3d161405fdb3` |
| Apple Watch profile | `983L2BB277` "BRICKS watch 1.6 Sync", UUID `238b2efd-575b-4974-9b75-7d7039acdb19` |
| Apple TV profile | `8B6Q2R5745` "BRICKS tvos 1.6 Sync", UUID `11012c2b-b5bf-4214-8d56-360b82e6abac` |
| Mac profile | `B7DCPM3AJ9` "BRICKS mac 1.6 Sync", UUID `bd1dbe12-216a-4074-83db-a04bfd24b79c` |
| Key material | `~/.keys/signing/` (owner-only; never commit) |

Why manual: the API key isn't allowed to use Apple's cloud-managed distribution
certificates ("Cloud signing permission error"), so automatic export fails. The older
distribution certificate `Q4L36FD425` has its private key on another Mac.

On a new Mac, run `appstore/tools/create-distribution-cert.sh` (creates a certificate
and imports it), then create and install a profile for it:

```bash
asc profiles create --name "BRICKS App Store" --profile-type IOS_APP_STORE --bundle ARK93CR9HR --certificate CERT_ID
asc profiles download --id PROFILE_ID --output ~/.keys/signing/BRICKS_AppStore.mobileprovision
asc profiles local install --path ~/.keys/signing/BRICKS_AppStore.mobileprovision
```

and put the new profile UUID in the matching `appstore/export/*.plist`. Profiles expire with
their certificate.

### Mac outside the App Store (GitHub releases)

| | |
|---|---|
| Certificate | `PZ9V89GR82` "Developer ID Application: Wilson Lam (76C669ZZ43)", G2, expires 2027-12-31. Key in `~/.keys/signing/developer-id.key` and the login keychain |
| Profile | "BRICKS Mac GitHub" (Developer ID), UUID `4feb8ae1-e660-4a83-abeb-1ebf46f1686f`, in `appstore/export/mac-github.plist` |
| Entitlements | `appstore/export/mac-github.entitlements`: iCloud key-value sync, no Game Center (Developer ID profiles can't have it) |
| Update signing | Sparkle EdDSA key, private half in the login keychain (account `bricks`); public key in `mac-github.sh` |
| Notarization | the same App Store Connect API key as `asc`, through `xcrun notarytool` |

Only the Account Holder can create a Developer ID certificate, and only on
developer.apple.com (the API refuses). To replace it: make a key and CSR with
`openssl req -new -newkey rsa:2048 -nodes`, upload the CSR under Certificates → + →
Developer ID Application, import the certificate with its key (a `-legacy` PKCS#12;
macOS can't read OpenSSL 3's default), then
`asc profiles create --profile-type MAC_APP_DIRECT --bundle ARK93CR9HR --certificate <id>`
and put the new profile's UUID in `appstore/export/mac-github.plist`. Losing the Sparkle
key means existing GitHub copies can't verify updates any more, so back up the keychain item.

## TestFlight builds and App Store releases

The routine for every change, from TestFlight to the App Store, is in
[RELEASE-PLAYBOOK.md](RELEASE-PLAYBOOK.md). `appstore/tools/testflight.sh` does the
TestFlight part: bump the build number, archive, upload, add notes and groups, and
submit for beta review. Run it with `--help` for options.

### Things that can fail validation

- **iPad orientations.** iPad multitasking requires all four orientations (ITMS-90474),
  so the iPad build supports every orientation and resizable windows, with a wide
  side-by-side layout (see the README). iPhone stays portrait-only. Don't fall back on
  `UIRequiresFullScreen`: it's deprecated and ignored in future releases.
- **Mentioning other games.** The README calls the game a take on another title; keep
  that name out of the App Store metadata and keywords (Guideline 2.3.7 / trademarks).

## Rebuilding the screenshots

The screenshots are real simulator captures placed inside generated marketing art. The
model only ever draws the backdrop and a device with a solid green screen; the app UI is
composited in afterwards, pixel for pixel, so it always matches the shipping app.

```bash
appstore/tools/capture.sh        # build for the simulator, capture appstore/raw/*.png
appstore/tools/generate-art.sh   # GPT Image 2 backdrops into appstore/art/ (skips existing)
appstore/tools/compose.sh        # composite and write appstore/screenshots/
```

- `capture.sh` stages each state with the DEBUG launch arguments (`-demo`,
  `-celebrate <n>`) plus `-bricks.darkMode` / `-bricks.bestScore`. The tray is dealt at
  random, so recaptures won't match the committed images exactly.
- `generate-art.sh` uses the `gpt-image-2` skill (Codex CLI on a ChatGPT subscription,
  never the paid API). Codex fails with `model_not_found` if `~/.codex/config.toml` pins a
  model ChatGPT logins can't use; pass a supported one by adding `-m <model>` to the
  `codex exec` call in the skill's `gen.sh` (models listed in
  `~/.codex/models_cache.json`).
- The art is optional: if image generation isn't available, any 1320×2868 / 2064×2752
  backdrop with a solid `#00FF00` screen area works with `compose.sh`.
- Always look at every composed image before uploading.

Mac, Apple TV and Vision Pro (landscape, four each) come from two more scripts:

```bash
appstore/tools/capture-wide.sh   # Mac window + Apple TV / Vision Pro simulators → appstore/raw/
appstore/tools/compose-wide.sh   # → appstore/screenshots/{mac,apple-tv,vision-pro}/
```

Their art is drawn in code (`compose-wide.swift`: the sky, floating bricks and headline),
not generated, so they need nothing but Xcode. Sizes: Mac 2880×1800 (`APP_DESKTOP`),
Apple TV and Vision Pro 3840×2160 (`APP_APPLE_TV`, `APP_APPLE_VISION_PRO`). The Mac
shots are the app's own window (`screencapture -l`), launched with every flag given a
value (`-demo YES`); a bare flag makes AppKit open the next word as a file and the app
starts without a window. Vision Pro needs ~30 seconds per launch before its window shows.
Upload with `asc screenshots upload --version-localization <id> --path
appstore/screenshots/<dir> --device-type <type>`.
