# BRICKS!

SwiftUI block puzzle for iPhone, iPad, Mac, Apple TV, Vision Pro and Apple Watch
(see README.md). Published by Wilson Lam's developer account with the `asc` CLI.

## Shipping changes

Follow [docs/RELEASE-PLAYBOOK.md](docs/RELEASE-PLAYBOOK.md). GitHub Actions releases; in short:

- **All new code goes to `dev` first:** commit on a working branch, push it to `origin`,
  and open a pull request into `dev`. Branch rules allow nothing else.
- **A merge into `dev` ships to TestFlight and the Play closed test automatically**
  (`.github/workflows/dev.yml`). Commit subjects become the What to Test notes. Don't run
  `testflight.sh` by hand unless the pipeline can't.
- **Then always ask the user, with AskUserQuestion, whether to also publish to the App
  Store.** Ask after every TestFlight build, even if they said no last time. No answer
  means `dev` only.
- **A merge into `main` submits to App Review** (iPhone/iPad, Mac, Vision Pro; never Apple
  TV) and releases once all are approved, iOS last. So **never open or merge a `dev` →
  `main` pull request without a yes for that release.** Its What's New and review notes
  must be in the pull request (`metadata/`).
- **The Mac and Android also ship on GitHub releases** from `main`, and update themselves.
- Raise `MARKETING_VERSION` (and Android `versionName`) on `dev` once a version is
  approved; CI picks build numbers and version codes and doesn't commit them.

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
  (since 2026-11-26). Push working branches to `origin` (`fork`, SuspectOnTheLam/bricks, is
  archived and read-only since 2026-12); work reaches `dev` by pull request, and `main`
  only from `dev`.
- Archive with the Xcode App Store Connect accepts (27.1, at
  `/Applications/Xcode-27.1.0.app`), not the newest one installed.
- Accounts, signing, Game Center, screenshots and one-time setup:
  [docs/PUBLISHING.md](docs/PUBLISHING.md).
