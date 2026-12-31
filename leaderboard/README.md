# BRICKS! leaderboard

A shared high-score board for every BRICKS! player — iPhone, iPad, Mac, Apple TV, Vision
Pro, Apple Watch and Android — next to Game Center and Play Games, which stay as they are.
It is a Cloudflare Worker (TypeScript, no framework) with a D1 database and a KV namespace.

- **Everyone signed in to Game Center or Google Play Games is on it**, under their
  Game Center alias or Play Games gamer name. No sign-up, nickname or opt-out in the app
  (Wilson, 2026-12-06): a game that could go to Game Center or Play Games counts here.
- **The server checks the account with Apple or Google**, not the device's word for it:
  Game Center's identity signature, or a Play Games server auth code (`src/identity.ts`).
- **Server-side plausibility limits** turn away impossible scores.
- **All-time and weekly boards.** A week starts Monday 00:00 UTC.
- **Moderation:** a name filter, plus admin commands to hide or rename a player.

Base URL: `https://bricks-leaderboard.wilsonlam-ca.workers.dev`.

```
src/
  app.ts           routes and handlers
  identity.ts      Game Center signature and Play Games auth-code checks
  plausibility.ts  every score bound, with the derivation from GameModel.swift
  nickname.ts      name rules, account name → board name, the filter (list in blocklist.ts)
  ratelimit.ts     per-IP limits in KV, salted-hash keys
  db.ts, week.ts, bytes.ts, http.ts, env.ts, index.ts
migrations/        D1 schema
test/              Vitest in the Workers runtime (fake Apple certificate, mocked Google)
tools/admin.sh     admin commands, token read from the macOS Keychain
tools/smoke.sh     read-only check of a deployment
```

## How a client uses it

1. **Sign in** whenever Game Center or Play Games says the player is signed in (each app
   start): `POST /v1/players` with the account proof. Keep the returned `playerId` on the
   device. **`playerId` is the player's credential**: never show it, log it or put it
   anywhere public. Each sign-in also brings the board name up to date with the account.
2. **During a game**, send progress to `POST /v1/progress` when the score improves.
3. **Each finished game** while signed in: `POST /v1/scores`. Keep games that couldn't be
   sent (offline) and send them later, oldest first.
4. **Show the boards** with `GET /v1/boards/...`. Anyone can read them, signed in or not.

Counting `moves` and `lines` (the server's bounds depend on it):

- `moves` = every successful placement in this game, **including ones later undone**.
- `lines` = every line cleared in this game, including undone ones.
- Persist both counters, and `durationSeconds`, in the saved game (so they survive a
  relaunch and the iPhone ↔ Watch hand-off). Only submit games whose counters started at a
  new game: a game already in progress when the app updates has no honest move count.
- `durationSeconds` = active play time in whole seconds; `endedAt` = Unix seconds.
- `gameId` = a UUID made when the game starts. Each game can have multiple progress updates and one final submission.

## API reference

All bodies are JSON (`Content-Type: application/json`), at most 32 KB. Errors look like:

```json
{ "error": "implausible", "message": "Score rejected: moves too fast.", "reason": "moves too fast" }
```

| status | `error` | when |
| --- | --- | --- |
| 400 | `bad_request`, `bad_json` | malformed input, or no `identity` (apps from before 1.9) |
| 401 | `invalid_identity` | Apple's signature or Google's code didn't check out |
| 403 | `signin_required` | a score from a player made before accounts: sign in first (that claims it) |
| 404 | `unknown_player`, `unknown_board`, `not_found` | `unknown_player`: sign in again |
| 409 | `duplicate_game` | |
| 422 | `implausible` (`reason` says which bound) | |
| 429 | `too_soon`, `rate_limited` | body and `Retry-After` header give `retryAfter` seconds |
| 503 | `identity_unavailable` | Apple or Google couldn't be reached (or the server's Google settings are missing): try later |

### `POST /v1/players` — sign in

Game Center (any Apple platform), from `GKLocalPlayer.local.fetchItems(forIdentityVerificationSignature:)`:

```json
→ { "platform": "ios", "nickname": "<GKLocalPlayer.local.alias>", "playerId": "<old ID, optional>",
    "identity": { "kind": "gamecenter", "teamPlayerId": "T:_8a3f...", "bundleId": "ca.wilsonlam.bricks",
                  "publicKeyUrl": "https://static.gc.apple.com/public-key/gc-prod-10.cer",
                  "signature": "<base64>", "salt": "<base64>", "timestamp": 1765000000000 } }
← 200 { "playerId": "Zq3k...", "nickname": "Wilson" }
```

The server fetches the certificate (only from an `https` `*.apple.com` URL, without following
redirects; it's cached), checks it's in date, and verifies the RSA-SHA256 signature over
`teamPlayerId ‖ bundleId ‖
timestamp (UInt64, big-endian) ‖ salt`. `bundleId` must be in `APPLE_BUNDLE_IDS` and the
timestamp within an hour of the server's clock. The alias comes from the app (Apple
doesn't sign it), so it goes through the same filter as any name.

Play Games (Android), from `GamesSignInClient.requestServerSideAccess(<web client ID>, false)`:

```json
→ { "platform": "android", "playerId": "<old ID, optional>",
    "identity": { "kind": "playgames", "authCode": "4/0Ab..." } }
← 200 { "playerId": "Zq3k...", "nickname": "BrickFan" }
```

The server trades the one-time code at `https://oauth2.googleapis.com/token` with the web
client's secret, then reads `https://games.googleapis.com/games/v1/players/me`: the
player's ID and gamer name both come from Google.

The account is the player (`gc:<teamPlayerId>` or `pg:<playerId>`): signing in again, on
any device, returns the same `playerId`, renamed if the account's name changed (unless
the admin renamed them). The board name is the account name with anything but letters,
digits, spaces and `_ - .` dropped and cut to 16; if that's too short or blocked, the
player is `Player 1234`, the same number every time.

`playerId` (optional) is the ID an older app made with a nickname. If that player has no
account yet, this account takes it over, keeping its scores; otherwise it is ignored.

### `POST /v1/progress` — in-progress games

Use the score request below with `savedAt` (Unix seconds at the move) in place of
`endedAt`. Keep the same game ID through completion. The response, authentication,
score checks and rate limits are the same. Send only improved scores, at most once
a minute, and prioritize the final submission. An update counts for all-time and
the UTC week of the save. Later scores cannot reduce a best, even after an undo.

Only the owner can replace a snapshot, with a newer save and at least as many moves.
A final submission closes the game. Conflicts return 409 and leave the boards intact.
The scores table keeps the latest snapshot (`in_progress = 1`, save time in `ended_at`)
until replaced, finalized or pruned. Clients that only send finished games still work.
The server cannot read devices' local saves or iCloud data.

### `POST /v1/scores`

```json
→ { "playerId": "Zq3k...", "platform": "ios", "appVersion": "1.9 (18)", "score": 1200,
    "lines": 40, "moves": 120, "durationSeconds": 600,
    "gameId": "6F1C2A8E-0C55-4D4C-9B7D-2B0C6E7F9A10", "endedAt": 1764676800 }
← 201 { "accepted": true, "verified": true, "week": "2026-11-30",
        "alltime": { "rank": 3, "best": 5400 }, "weekly": { "rank": 1, "best": 1200 } }
```

`platform` is one of `ios`, `ipados`, `macos`, `tvos`, `visionos`, `watchos`, `android`.
`alltime`/`weekly` are the player's standing after this game (null if hidden). The game
counts for the week in which it **ended** (so a game finished on Sunday night and sent on
Monday lands on last week's board). A `proof` member, which apps before 1.9 send, is
ignored. `verified` is always true now: every game comes from a signed-in account.

### `GET /v1/boards/:board`

`:board` is `alltime` or `weekly`. Query: `limit` 1–100 (default 100), `verified=all|only`
(default `all`), and for weekly, `week=YYYY-MM-DD` (a Monday) for a past week.

```json
← 200 { "board": "weekly", "week": "2026-11-30", "verified": "all",
        "entries": [ { "rank": 1, "nickname": "Bob", "score": 4000, "platform": "android", "verified": true },
                     { "rank": 2, "nickname": "Alice", "score": 3000, "platform": "ios", "verified": true },
                     { "rank": 2, "nickname": "Carol", "score": 3000, "platform": "macos", "verified": true } ] }
```

Each account keeps its own best. On each board, visible accounts with exactly the same
display name from the same service share one row and rank. The highest score wins, then
the earliest achievement. This also applies to personal ranks and nearby entries.
Legacy accounts, admin overrides and placeholders like `Player 1234` stay separate.
Names can collide after filtering or truncation. This rule only affects display and
never changes account ownership, authentication, or score history.

Ties share a rank (1, 2, 2, 4) and are listed
in the order they got there. `verified=only` is kept for older apps; since every game is
from a signed-in account, it shows the same board (scores from before 1.9 that weren't
attested aside).

### `GET /v1/boards/:board/around/:playerId`

Query: `count` 0–25 (default 5) entries either side, plus `verified` and `week` as above.

```json
← 200 { "board": "alltime", "verified": "all",
        "me": { "rank": 5, "nickname": "Me", "score": 1400, "platform": "ios", "verified": true, "you": true },
        "entries": [ { "rank": 3, ... }, { "rank": 4, ... }, { "rank": 5, ..., "you": true }, { "rank": 6, ... }, { "rank": 7, ... } ] }
```

`me` is null (and `entries` empty) when the player has no score on that board.

Board pages are cached for 30 seconds (Cache API; the weekly key turns over at Monday
00:00 UTC); `around` is personal and sent with `no-store`. Public reads
send `Access-Control-Allow-Origin: *`; other methods have no CORS headers.
Note: Cloudflare documents that Cache API operations have no effect on `*.workers.dev`
hostnames, so this caching should only take effect once the Worker is on a custom domain
(the `x-cache: HIT|MISS` header shows which); on workers.dev every read goes to D1, which
is fine at this scale.

## Limits

- Points per move (sustained) ≤ 36; at least 0.25 s a move; `lines ≤ 6 × moves`.
- `endedAt` no more than 2 minutes in the future or 7 days in the past; each `gameId` once.
- One submission per player per 5 s. A duplicate (409) doesn't count toward that; clients
  sending a queue wait the 429's `retryAfter` and carry on.
- Per IP per hour (`LIMIT_IP_<BUCKET>_PER_HOUR`): 60 sign-ins, 120 score submissions.

**Where 36 comes from** (full derivation in `src/plausibility.ts`): a placement scores its
cells (≤ 9); a clear scores the cells it removes, ×1.5 when it is more than one line; a
gift collected while every power-up is at its cap scores 100. The best single move is a
five-bar completing 1 row and 5 columns: 5 + round(55 × 1.5) = 88. But every cleared cell
was placed by an earlier move, so over a game the score is at most 9m + 1.5 × 9m + 0.5m
(rounding) + 100g = 23m + 100g, and gifts only appear every ≥ 280 points (g ≤ S/280), so
S ≤ 23m × 280/180 ≈ 35.8m. Real games average roughly 9–12 points a move.

The per-player limit is a compare-and-set in D1 (KV is eventually consistent and can't do
it exactly). The per-IP limits live in KV, so they are approximate across Cloudflare
locations — a brake on floods, not an exact quota. KV failures fail open.

**What this does and doesn't stop.** Like Game Center and Play Games themselves, the board
trusts a signed-in player's app for the score: someone who writes their own requests can
post a made-up score under their own account, within the limits above. They can't post
as someone else, and the admin can hide them. (Until 1.9 the board required App Attest /
Play Integrity instead, which shut out Macs and every device that couldn't attest.)

## Nicknames and moderation

Names come from the player's Game Center or Play Games account (see sign-in above). The
filter (`src/nickname.ts`, words in `src/blocklist.ts`) folds case, accents, look-alike
Cyrillic/Greek letters and leetspeak (`0→o 1→i/l 3→e 4→a 5→s 7→t …`), ignores separators
(`f.u.c.k`), and lets letters stretch (`fuuuck`). "contains" words are blocked anywhere;
short "token" words (`ass`, `cum`, `paki`, `sb` …) only as a whole word or the whole name,
so *Classy*, *Cucumber* and *Pakistan Fan* pass. The list covers English slurs and
profanity, Simplified and Traditional Chinese profanity and slurs, common pinyin
(`caonima`, `nmsl` …), and staff-sounding names (`admin`, `official` …). It will never be
complete: that is what the admin commands are for.

## Admin

The admin token is a Worker secret and is also in the macOS Keychain (service
`bricks-leaderboard-admin`, account `admin`). `tools/admin.sh` reads it from there:

```sh
export BRICKS_LEADERBOARD_URL=https://bricks-leaderboard.<subdomain>.workers.dev
tools/admin.sh players [query] [limit]     # recent players: ID, nickname, account, best, games, hidden
tools/admin.sh scores [playerId] [limit]   # recent submissions, with the account kind
tools/admin.sh hide <playerId>             # off every board (they can still submit)
tools/admin.sh unhide <playerId>
tools/admin.sh rename <playerId> [name]    # no name → "Player 1234"; sign-ins keep it
tools/admin.sh delete <playerId>           # remove the player and everything about them
tools/admin.sh blocklist                   # words added on top of the built-in list
tools/admin.sh block <word> [contains|token] [keep]   # also renames players it catches, unless "keep"
tools/admin.sh unblock <word>
tools/admin.sh board [alltime|weekly] [all|only]
```

The endpoints behind it take `Authorization: Bearer <ADMIN_TOKEN>`:
`GET /v1/admin/players?q=&limit=`, `GET /v1/admin/scores?player=&limit=`,
`POST /v1/admin/players/:id/hide|unhide`, `POST /v1/admin/players/:id/rename`
(`{"nickname": "..."}` optional), `DELETE /v1/admin/players/:id`,
`GET|POST /v1/admin/blocklist` (`{"word": "...", "mode": "contains"|"token",
"renameExisting": true}`), `DELETE /v1/admin/blocklist/:word`.

To rotate the token:

```sh
security delete-generic-password -s bricks-leaderboard-admin -a admin
T=$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=\n')
security add-generic-password -s bricks-leaderboard-admin -a admin -w "$T"
printf %s "$T" | npx wrangler secret put ADMIN_TOKEN; unset T
```

## Deploying

```sh
npm test                 # Vitest in the Workers runtime
npm run typecheck        # regenerates worker-configuration.d.ts, then tsc
npm run dev              # local Worker on :8787 with a local D1 (npm run migrate:local first)
npm run migrate:remote   # apply new files in migrations/ (before deploying code that needs them)
npm run deploy
tools/smoke.sh https://bricks-leaderboard.wilsonlam-ca.workers.dev
```

Settings live in `[vars]` in `wrangler.toml` (`APPLE_BUNDLE_IDS`, `GOOGLE_WEB_CLIENT_ID`,
and optionally `LIMIT_IP_*` overrides). Secrets go in with `npx wrangler secret put NAME`,
never in the repo: `ADMIN_TOKEN` and `GOOGLE_WEB_CLIENT_SECRET`.

## Google setup (Play Games sign-in)

1. In Google Cloud (project `regal-eon-175508`, the one Play Games uses) → *APIs &
   Services → Credentials*, create an **OAuth client ID** of type **Web application**
   (no origins or redirect URIs needed). Its ID goes in `GOOGLE_WEB_CLIENT_ID` in
   `wrangler.toml` and in the Android app's `play_games_server_client_id`; its secret goes
   in with `npx wrangler secret put GOOGLE_WEB_CLIENT_SECRET`.
2. In Play Console → *Play Games Services → Configuration → Credentials*, add a **Game
   server** credential using that OAuth client, and publish the change.
3. The Play Integrity link and the `GOOGLE_SA_JSON` service account from before 1.9 aren't
   used any more.

## Privacy

What the leaderboard stores, and for how long:

| data | where | kept |
| --- | --- | --- |
| the account it belongs to (Game Center team player ID or Play Games player ID), the board name, a random player ID, created/updated times, last-submission time, hidden and renamed flags | D1 `players` | until deleted on request; a player who never posts a score is deleted after 30 days |
| each submitted game: score, lines, moves, duration, platform, app version, game ID, end time, received time, which kind of account | D1 `scores` | 90 days |
| each player's best score per board (all-time, and each week) with its platform and time | D1 `bests` | all-time: until deleted; weekly: 12 weeks |
| per-IP request counts, keyed by a SHA-256 of the IP with a random salt that changes daily | KV | about an hour; the salt itself is deleted after 2 days, after which the hashes can't be linked to an address |

Not stored: real names, emails, Apple ID or Google account email, device identifiers,
advertising IDs, raw IP addresses, locations. The Game Center team player ID is specific
to this developer's games; the Play Games player ID is specific to Play Games. Per-request
invocation logs are switched off in `wrangler.toml`; the Worker's own log lines never
include IPs, account IDs or player IDs. Cloudflare, as the host, processes IP addresses to
serve requests; Apple and Google see the sign-in check.

Shown publicly: the board name (the account's alias or gamer name), score, rank and
platform. Never shown: the account ID or the player ID.

Deleting: Wilson deletes a player on request (the privacy page gives the address):
`tools/admin.sh players <name>` to find them, then `tools/admin.sh delete <playerId>`.
That removes everything above at once (cached board pages may show the name for up to 30
more seconds). If they're still signed in to Game Center or Play Games, their next game
puts them back, so the privacy page says to sign out of it on that device too.

For the App Store privacy label this is "User ID" (the Game Center player ID), "Other
User Content" (the name) and "Gameplay Content" (scores), linked to the user, not used
for tracking. For Google Play's data safety form: "Personal info → User IDs" (Play Games
player ID), "App activity → Other user-generated content" (name) and "App activity →
Other actions" (scores), collected, not shared, for app functionality, deletable on
request; optional, since signing in to Play Games is.

## What the tests cover, and what they can't

`npm test` runs in workerd with a local D1 and KV:

- **Game Center sign-in** against a test certificate served from a fake
  `static.gc.apple.com`: good signatures, the Watch bundle, another player's ID, wrong
  salt, wrong bundle, stale timestamps, another key, non-Apple and missing certificate
  URLs, Game Center from Android, and certificate caching.
- **Play Games sign-in** against a mocked Google: the code exchange (client ID and secret
  checked by the mock, `redirect_uri` empty), one-time codes, made-up codes, Google down,
  and missing or wrong server settings.
- Claiming players from before accounts, renames following the account, rude or unusable
  account names, admin renames sticking, plausibility bounds, the name filter, weeks,
  per-player and per-IP rate limits, weekly rollover, ranks and ties, `around`, caching
  and CORS, hide, admin rename and blocklist, delete, and housekeeping.

Not verifiable without real devices: a genuine Game Center signature and a genuine Play
Games auth code. The code follows Apple's and Google's documented formats; the first
TestFlight and Play builds are the real test.
