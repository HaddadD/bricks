# BRICKS!

SwiftUI block puzzle for iPhone, iPad, Mac, Apple TV, Vision Pro and Apple Watch
(see README.md). Published by Wilson Lam's developer account with the `asc` CLI.

## Shipping changes

Follow [docs/RELEASE-PLAYBOOK.md](docs/RELEASE-PLAYBOOK.md). In short:

- **Every app change goes to TestFlight straight away, without asking:** commit, then
  run `appstore/tools/testflight.sh --notes <file> <platforms>`, commit the build number,
  push, and report.
- **Then always ask the user, with AskUserQuestion, whether to also publish to the App
  Store.** Ask after every TestFlight upload, even if they said no last time. No answer
  means TestFlight only.
- **Never attach a build to an App Store version or submit for App Review without a
  yes for that release.**
- **The Mac and Android also ship on GitHub releases** and update themselves: after a
  Mac TestFlight build, `appstore/tools/mac-github.sh --publish` (see the playbook).
- App Store releases move every platform together and release iOS last: copies up to
  1.7.1 compare every platform against the iPhone version (1.7.2 checks per platform).

## Ground rules

- The app is in English and 33 other languages (from 1.7 build 11); the App Store
  listing and Game Center text are in English, Simplified Chinese (`zh-Hans`) and
  Traditional Chinese (`zh-Hant`). Every new on-screen string needs a translation in
  every language in `BRICKS/Localizable.xcstrings` (`appstore/tools/strings-merge.py`
  adds one), and `python3 appstore/tools/strings-check.py` must pass before a TestFlight
  upload. A `String` that reaches the screen must be looked up
  (`String(localized:)` or `LocalizedStringKey`); `Text("literal")` is looked up already.
  New App Store text goes in each `metadata/**/<locale>.json`, and new Game Center items
  in `metadata/gamecenter/<locale>.json`.
- The repo is public: keep API key and issuer IDs, `.p8` files, profiles and phone
  numbers out of it.
- `origin` is HaddadD/bricks, Daniel Haddad's repo; SuspectOnTheLam has write access
  (since 2026-11-26). Push working branches to both `origin` and `fork` (SuspectOnTheLam/bricks);
  work reaches `main` by pull request (PR #1 is `app-store-publishing`).
- Archive with the Xcode App Store Connect accepts (27.1, at
  `/Applications/Xcode-27.1.0.app`), not the newest one installed.
- Accounts, signing, Game Center, screenshots and one-time setup:
  [docs/PUBLISHING.md](docs/PUBLISHING.md).
