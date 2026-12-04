# BRICKS! leaderboard

A shared high-score board for every BRICKS! player — iPhone, iPad, Mac, Apple TV, Vision
Pro, Apple Watch and Android — next to Game Center and Play Games, which stay as they are.
It is a Cloudflare Worker (TypeScript, no framework) with a D1 database and a KV namespace.

- **Opt-in**, and the only personal data is a nickname the player chooses.
- **All-time and weekly boards.** A week starts Monday 00:00 UTC.
- **Fake scores are refused** by App Attest (Apple), Play Integrity (Android) and
  server-side plausibility limits. Devices that can't attest may still submit, marked
  unverified, under stricter limits — and the policy can be tightened per platform.
- **Moderation:** a nickname filter, plus admin commands to hide a player or a name.

Base URL: `https://bricks-leaderboard.<subdomain>.workers.dev` — see
[Deploying](#deploying): the Cloudflare account has no workers.dev subdomain yet.

```
src/
  app.ts           routes and handlers
  appattest.ts     App Attest attestation + assertion verification (Apple root CA embedded)
  playintegrity.ts Play Integrity: service-account JWT, decodeIntegrityToken, verdict checks
  proof.ts         turns a request's "proof" into verified / unverified / rejected
  plausibility.ts  every score bound, with the derivation from GameModel.swift
  nickname.ts      nickname rules and the offensive-word filter (list in blocklist.ts)
  ratelimit.ts     per-IP limits in KV, salted-hash keys
  canonical.ts     canonical JSON for signed bodies
  db.ts, week.ts, cbor.ts, bytes.ts, http.ts, env.ts, index.ts
migrations/        D1 schema
test/              Vitest in the Workers runtime (synthetic App Attest CA, mocked Google)
tools/admin.sh     admin commands, token read from the macOS Keychain
tools/smoke.sh     end-to-end check of a deployment, leaving nothing behind
```

## How a client uses it

1. **Opt in.** `POST /v1/players` with a nickname. Keep the returned `playerId` in the
   synced save (iCloud key-value store / Play Games Saved Games), so the player is one
   entry across their devices. **`playerId` is the player's credential**: never show it,
   log it or put it anywhere public.
2. **Apple devices, once per device:** if `DCAppAttestService.shared.isSupported`, generate
   a key, `POST /v1/attest/challenge`, call `attestKey(keyId, clientDataHash:
   SHA256(challenge))`, and `POST /v1/attest/apple`. Keep the `keyId` in local (not synced)
   storage — keys belong to one device. If attestation fails, carry on unverified.
3. **Each finished game:** build the score body, sign it (App Attest assertion, or a Play
   Integrity token), and `POST /v1/scores`. Without a proof it is accepted as unverified
   where the platform allows it.
4. **Show the boards** with `GET /v1/boards/...`.

Counting `moves` and `lines` (the server's bounds depend on it):

- `moves` = every successful placement in this game, **including ones later undone**.
- `lines` = every line cleared in this game, including undone ones.
- Persist both counters, and `durationSeconds`, in the saved game (so they survive a
  relaunch and the iPhone ↔ Watch hand-off). Only submit games whose counters started at a
  new game: a game already in progress when the app updates has no honest move count.
- `durationSeconds` = active play time in whole seconds; `endedAt` = Unix seconds.
- `gameId` = a UUID made when the game starts. Each game can be submitted once.

## API reference

All bodies are JSON (`Content-Type: application/json`), at most 32 KB. Errors look like:

```json
{ "error": "invalid_nickname", "message": "That nickname isn't allowed.", "reason": "blocked" }
```

| status | `error` | when |
| --- | --- | --- |
| 400 | `bad_request`, `bad_json`, `invalid_challenge` | malformed input |
| 401 | `invalid_proof`, `unknown_key`, `invalid_attestation` | a proof that doesn't verify; `unknown_key` means attest the device again |
| 403 | `attestation_required` | the platform requires a proof and none counted (`reason` may say why) |
| 404 | `unknown_player`, `unknown_board`, `not_found` | `unknown_player`: register again |
| 409 | `duplicate_game`, `key_exists` | |
| 422 | `invalid_nickname` (`reason`: `length`, `characters`, `blocked`), `implausible` (`reason` says which bound) | |
| 429 | `too_soon`, `rate_limited` | body and `Retry-After` header give `retryAfter` seconds |

### Canonical JSON (what gets signed)

Score, rename and delete requests are signed over **SHA-256 of the canonical JSON of the
request body without its `proof` member**:

- object keys sorted by Unicode code point (all keys are ASCII, so plain byte order);
- no whitespace;
- strings escaped like `JSON.stringify`: only `"`, `\` and U+0000–U+001F (`\b \f \n \r \t`,
  others `\u00xx` lowercase); `/` and non-ASCII written as raw UTF-8;
- numbers are integers only, in plain decimal (no fractions, exponents or `-0`);
- `true`, `false`, `null` literally; arrays in order.

The server rebuilds these bytes from the parsed body, so field order and spacing in the
request don't matter — but every value must survive the round trip exactly. In Swift,
`JSONEncoder` with `outputFormatting = [.sortedKeys, .withoutEscapingSlashes]` produces it
for these bodies. Example:

```
{"appVersion":"1.8 (3)","durationSeconds":600,"endedAt":1764676800,"gameId":"6F1C...","lines":40,"moves":120,"platform":"ios","playerId":"Zq3...","score":1200}
```

### Proofs

The optional `proof` member of a signed body is one of:

```json
{ "kind": "appattest", "keyId": "<base64 keyId>", "assertion": "<base64 assertion>" }
{ "kind": "playintegrity", "token": "<integrity token>" }
{ "kind": "none" }
```

- **App Attest:** `assertion = generateAssertion(keyId, clientDataHash: SHA256(canonical))`.
  The server checks the signature with the key stored at attestation, the rpIdHash, and
  that the counter is strictly greater than the last one it saw from that key (then
  stores it). `keyId` must belong to `playerId`.
- **Play Integrity:** request a standard token with `requestHash`, or a classic one with
  `nonce`, set to `base64url(SHA256(canonical))` (no padding). The server has Google
  decode it and requires `requestPackageName = ca.wilsonlam.bricks`, the matching
  hash/nonce, a timestamp under 5 minutes old, and `MEETS_DEVICE_INTEGRITY` (or
  `MEETS_STRONG_INTEGRITY`). `appRecognitionVerdict` is **recorded, not required**, so the
  GitHub-released APK (different signing key) counts.
- A proof that is wrong (bad signature, wrong body, another player's key, old counter, a
  token for another request) is **rejected** with 401. A proof that is genuine but weak
  (device below `MEETS_DEVICE_INTEGRITY`) or can't be checked (Google unreachable, no
  service account configured) makes the request **unverified** instead, with `reason`
  `device_integrity` or `integrity_unavailable`.

### `POST /v1/players` — register

```json
→ { "nickname": "Brick Layer" }
← 201 { "playerId": "Zq3k9V0b0x2WmS8pQf1aLg", "nickname": "Brick Layer" }
```

Nicknames are trimmed, NFKC-normalized, with runs of spaces collapsed; 3–16 characters
(grapheme clusters) of letters in any script, digits, space, `_`, `-`, `.`, with at least
one letter or digit, and must pass the filter. Nicknames need not be unique.

### `PATCH /v1/players/:id` — rename (signed)

```json
→ { "action": "rename", "playerId": "Zq3k...", "platform": "ios", "nickname": "New Name",
    "ts": 1764676800, "proof": { "kind": "appattest", "keyId": "...", "assertion": "..." } }
← 200 { "playerId": "Zq3k...", "nickname": "New Name", "verified": true }
```

`ts` is the current Unix time in seconds (±5 minutes). Authenticated like a score: a
valid proof, or none where `platform` may submit unverified.

### `DELETE /v1/players/:id` — delete everything (signed)

```json
→ { "action": "delete", "playerId": "Zq3k...", "platform": "macos", "ts": 1764676800 }
← 200 { "deleted": true }
```

Removes the player, their scores, bests and App Attest keys. A proof is checked if sent,
but deleting never *requires* attestation — possession of `playerId` is enough — so
nobody is stuck with their data because their device can't attest.

### `POST /v1/attest/challenge`

```json
← 200 { "challenge": "2zbso4vp5tzHdgFS7ZwNbNdKNcmaDC5jBCJ-mpHtOLY", "expiresInSeconds": 300 }
```

One use, 5 minutes. Attest with `clientDataHash = SHA256(UTF-8 bytes of challenge)`.

### `POST /v1/attest/apple`

```json
→ { "playerId": "Zq3k...", "keyId": "<base64>", "challenge": "<from above>",
    "attestationObject": "<base64>" }
← 201 { "keyId": "<base64>", "environment": "production" }
```

Verified per Apple's *Validating apps that connect to your server*: the x5c chain to the
Apple App Attestation Root CA, the nonce extension (`1.2.840.113635.100.8.2`) =
SHA256(authData ‖ SHA256(challenge)), SHA256(public key) = keyId = credential ID,
rpIdHash = SHA256 of an App ID in `APPLE_APP_ID` (`76C669ZZ43.ca.wilsonlam.bricks`, or
`76C669ZZ43.ca.wilsonlam.bricks.watchkitapp` for the Watch app), counter 0, and aaguid `appattest`
(`appattestdevelop` only with `ALLOW_DEV_ATTESTATION=1`). Up to 20 keys per player: registering one more
drops the key used longest ago, so a player is never locked out.

### `POST /v1/scores` (signed)

```json
→ { "playerId": "Zq3k...", "platform": "ios", "appVersion": "1.8 (3)", "score": 1200,
    "lines": 40, "moves": 120, "durationSeconds": 600,
    "gameId": "6F1C2A8E-0C55-4D4C-9B7D-2B0C6E7F9A10", "endedAt": 1764676800,
    "proof": { "kind": "appattest", "keyId": "...", "assertion": "..." } }
← 201 { "accepted": true, "verified": true, "week": "2026-11-30",
        "alltime": { "rank": 3, "best": 5400 }, "weekly": { "rank": 1, "best": 1200 } }
```

`platform` is one of `ios`, `ipados`, `macos`, `tvos`, `visionos`, `watchos`, `android`.
`alltime`/`weekly` are the player's standing after this game (null if hidden). The game
counts for the week in which it **ended** (so a game finished on Sunday night and sent on
Monday lands on last week's board).

### `GET /v1/boards/:board`

`:board` is `alltime` or `weekly`. Query: `limit` 1–100 (default 100), `verified=all|only`
(default `all`), and for weekly, `week=YYYY-MM-DD` (a Monday) for a past week.

```json
← 200 { "board": "weekly", "week": "2026-11-30", "verified": "all",
        "entries": [ { "rank": 1, "nickname": "Bob", "score": 4000, "platform": "android", "verified": true },
                     { "rank": 2, "nickname": "Alice", "score": 3000, "platform": "ios", "verified": true },
                     { "rank": 2, "nickname": "Carol", "score": 3000, "platform": "macos", "verified": false } ] }
```

Each player appears once, with their best. Ties share a rank (1, 2, 2, 4) and are listed
in the order they got there. With `verified=only` the board holds each player's best
*verified* game, even if their overall best was unverified.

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

| | verified | unverified |
| --- | --- | --- |
| points per move (sustained) | ≤ 36 | ≤ 24 (`UNVERIFIED_MAX_POINTS_PER_MOVE`) |
| seconds per move | ≥ 0.25 | ≥ 0.5 (`UNVERIFIED_MIN_SECONDS_PER_MOVE`) |
| submissions per player | 1 per 5 s | 1 per 30 s (`UNVERIFIED_SUBMIT_INTERVAL_SECONDS`) |

A game turned away for its proof (401/403) or as a duplicate (409) doesn't count toward
that interval. Clients sending a queue wait the 429's `retryAfter` and carry on.

Both: `lines ≤ 6 × moves`; `endedAt` no more than 2 minutes in the future or 7 days in the
past; each `gameId` once. Per IP per hour (`LIMIT_IP_<BUCKET>_PER_HOUR`): 10
registrations, 30 attestation calls, 120 score submissions, 30 renames/deletes.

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

### Verified vs unverified: the trade-off

Some players can't attest: Macs where `DCAppAttestService.isSupported` is false, the Mac
copy from GitHub, simulators, Android devices without Google Play services or below
`MEETS_DEVICE_INTEGRITY`, and anyone during an Apple or Google outage. Turning them away
would shut honest players out; letting them in means anyone who can write an HTTP request
can post a score as "macOS". The middle ground here:

- Unverified scores are accepted (`verified: false`) under tighter bounds, so the most a
  forger can do is a plausible-looking score at ≤ 24 points a move with ≥ 0.5 s a move —
  still a big number over a long fake game. Plausibility can only bound, not prove.
- Every entry says whether it was verified, so the app can badge them, and the board can
  be read with `?verified=only` to show only attested games.
- **Live setting: `REQUIRE_ATTESTATION = "all"`** (Wilson, 2026-12-01): every score and
  rename must carry a proof that verifies, on every platform. Unverified games, weak
  Play Integrity verdicts and proofs that can't be checked (Google not set up yet) are
  refused with 403 `attestation_required`. The rest of this section describes what the
  other settings would allow.
- `REQUIRE_ATTESTATION` (`all`, or a comma-separated list of platforms, in `wrangler.toml`) refuses
  unverified submissions from the listed platforms. It starts empty. Once the clients
  have shipped and attestation is seen to work, a sensible next step is
  `"ios,ipados,visionos,tvos,watchos,android"` — leaving `macos` open — and it needs no app
  update: edit, `npm run deploy`.
- Wilson can hide anyone who games it.

If cheating on the open board becomes a problem, switch the app's default view to
`verified=only` and/or tighten `REQUIRE_ATTESTATION`.

## Nicknames and moderation

The filter (`src/nickname.ts`, words in `src/blocklist.ts`) folds case, accents, look-alike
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
tools/admin.sh players [query] [limit]     # recent players: ID, nickname, best, games, keys, hidden
tools/admin.sh scores [playerId] [limit]   # recent submissions, with proof and verdict
tools/admin.sh hide <playerId>             # off every board (they can still submit)
tools/admin.sh unhide <playerId>
tools/admin.sh rename <playerId> [name]    # no name → "Player 1234"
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

Already done: the D1 database and KV namespace exist (IDs in `wrangler.toml`), the
migration is applied to the remote database, the Worker script is uploaded, and the
`ADMIN_TOKEN` secret is set. **Not done:** the account has no workers.dev subdomain, so
the Worker has no URL and its daily cron isn't registered yet.

1. Create the subdomain: open **Workers & Pages** in the Cloudflare dashboard once (it is
   created automatically), or pick one under *Account settings → workers.dev subdomain*.
2. `cd leaderboard && npm ci && npm run deploy` — this enables the workers.dev URL and the
   cron trigger.
3. `tools/smoke.sh https://bricks-leaderboard.<subdomain>.workers.dev` — reads the boards,
   gets a challenge, posts one unverified Mac game as `TEST smoke check`, sees it on the
   weekly board, deletes it, and checks the board is empty again.

Day-to-day:

```sh
npm test                 # Vitest in the Workers runtime
npm run typecheck        # regenerates worker-configuration.d.ts, then tsc
npm run dev              # local Worker on :8787 with a local D1 (npm run migrate:local first)
npm run migrate:remote   # apply new files in migrations/
npm run deploy
```

Settings live in `[vars]` in `wrangler.toml` (`REQUIRE_ATTESTATION`,
`ALLOW_DEV_ATTESTATION`, and optionally the `UNVERIFIED_*` and `LIMIT_IP_*` overrides).
Secrets go in with `npx wrangler secret put NAME`, never in the repo: `ADMIN_TOKEN` (set)
and `GOOGLE_SA_JSON` (not set yet).

## Google setup still needed (Play Integrity)

Until this is done, Android submissions are refused (`reason: "integrity_unavailable"`),
since `REQUIRE_ATTESTATION` is `all`.

1. In Play Console → *App integrity* → *Play Integrity API*, link a Google Cloud project
   to the app `ca.wilsonlam.bricks`, and enable the Play Integrity API in that project.
2. In that Cloud project, create a service account (no project roles needed) and a JSON
   key for it.
3. `npx wrangler secret put GOOGLE_SA_JSON < key.json`, then delete `key.json`.
4. The Worker signs a JWT for the `https://www.googleapis.com/auth/playintegrity` scope
   with that key and calls
   `POST https://playintegrity.googleapis.com/v1/ca.wilsonlam.bricks:decodeIntegrityToken`.
5. Client: standard requests are recommended (`StandardIntegrityManager`, warm the token
   provider at launch, `requestHash = base64url(SHA256(canonical body))`). Classic
   requests with the same value as `nonce` work too.
6. Optional: in Play Console's integrity settings, the GitHub APK's signing certificate
   can be added so it is recognised; the server doesn't require it either way.

## Privacy

What the leaderboard stores, and for how long:

| data | where | kept |
| --- | --- | --- |
| nickname, random player ID, created/updated times, last-submission time, hidden flag | D1 `players` | until the player deletes it; a player who never submits a score is deleted after 30 days |
| each submitted game: score, lines, moves, duration, platform, app version, game ID, end time, received time, whether verified, which proof, Play Integrity verdict labels (device, app recognition, licensing) | D1 `scores` | 90 days |
| each player's best score per board (all-time, and each week) with its platform and time | D1 `bests` | all-time: until deleted; weekly: 12 weeks |
| App Attest public keys (one per Apple device), their counter, environment and times | D1 `attest_keys` | until the player deletes it |
| attestation challenges | KV | 5 minutes |
| per-IP request counts, keyed by a SHA-256 of the IP with a random salt that changes daily | KV | about an hour; the salt itself is deleted after 2 days, after which the hashes can't be linked to an address |

Not stored: names, emails, accounts, device identifiers, advertising IDs, raw IP
addresses, locations. The App Attest key and Play Integrity token prove that a request came
from a genuine copy of the app; the key is random per install and isn't tied to Apple ID,
and the Integrity verdict contains no device or account identifier. Per-request invocation
logs are switched off in `wrangler.toml`; the Worker's own log lines never include IPs or
player IDs. Cloudflare, as the host, processes IP addresses to serve requests.

Shown publicly: nickname, score, rank, platform and whether the score was verified.
Never shown: the player ID.

Deleting: in the app, `DELETE /v1/players/:id` removes the player and everything above
immediately (cached board pages may show the name for up to 30 more seconds). Wilson can
also delete any player on request: `tools/admin.sh delete <playerId>` (find it with
`tools/admin.sh players <nickname>`).

For the App Store privacy label this is "Other User Content" (the nickname) and "Gameplay
Content" (scores), linked to the player via the leaderboard's own random ID but not to
their identity, not used for tracking. For Google Play's data safety form: "App activity
→ Other user-generated content" (nickname) and "App activity → Other actions" (scores),
collected, not shared, optional (opt-in), deletable on request.

## What the tests cover, and what they can't

`npm test` runs in workerd with a local D1 and KV:

- **App Attest** against a synthetic root and intermediate CA generated in the test and
  injected in place of Apple's root: valid attestation; wrong root; Apple's real root
  rejecting the synthetic chain; expiry; nonce, challenge, keyId, credential ID, rpIdHash,
  counter, fmt and aaguid rules; development keys behind the flag; assertions with
  increasing counters, replays, wrong data, wrong key, wrong rpId, tampered signatures.
- **Play Integrity** with a mocked Google: the RS256 service-account JWT (signature checked
  by the mock), token caching, decode errors, request hash / nonce, package, freshness,
  device verdicts, and recording but not requiring `PLAY_RECOGNIZED`.
- Plausibility bounds, nickname filtering, canonical JSON, CBOR, weeks, per-player and
  per-IP rate limits, weekly rollover, ranks and ties, `around`, verified-only boards,
  caching and CORS, hide, admin rename and blocklist, delete, and housekeeping.

Not verifiable without real devices: a genuine attestation and assertion from an Apple
device, and a genuine Play Integrity token decoded by Google. The code follows Apple's and
Google's documented formats, and the embedded Apple root's SHA-256 fingerprint is checked
in the tests, but the first real-device runs are the real test — try them with a
TestFlight build (production App Attest) before relying on `REQUIRE_ATTESTATION`.
