-- BRICKS! leaderboard schema. All times are Unix milliseconds (UTC).

-- One row per player. A player is one entry on the boards across all their devices: the
-- client keeps playerId in its synced save. playerId is random and is the player's
-- credential, so it is never shown on a public board.
CREATE TABLE players (
  id              TEXT PRIMARY KEY,
  nickname        TEXT NOT NULL,
  hidden          INTEGER NOT NULL DEFAULT 0,  -- 1 = hidden from every board by the admin
  created_at      INTEGER NOT NULL,
  updated_at      INTEGER NOT NULL,
  last_submit_at  INTEGER                      -- for the per-player submission rate limit
);
CREATE INDEX players_created ON players (created_at);

-- App Attest keys, one per Apple device. key_id is Apple's keyId (base64 of the SHA-256
-- of the public key); public_key is the 65-byte uncompressed P-256 point, in base64.
CREATE TABLE attest_keys (
  key_id        TEXT PRIMARY KEY,
  player_id     TEXT NOT NULL REFERENCES players (id) ON DELETE CASCADE,
  public_key    TEXT NOT NULL,
  counter       INTEGER NOT NULL,
  environment   TEXT NOT NULL,                 -- 'production' or 'development'
  created_at    INTEGER NOT NULL,
  last_used_at  INTEGER NOT NULL
);
CREATE INDEX attest_keys_player ON attest_keys (player_id);

-- Every accepted game. Pruned after 90 days (bests below are kept).
CREATE TABLE scores (
  id                INTEGER PRIMARY KEY AUTOINCREMENT,
  game_id           TEXT NOT NULL UNIQUE,
  player_id         TEXT NOT NULL REFERENCES players (id) ON DELETE CASCADE,
  score             INTEGER NOT NULL,
  lines             INTEGER NOT NULL,
  moves             INTEGER NOT NULL,
  duration_seconds  INTEGER NOT NULL,
  platform          TEXT NOT NULL,
  app_version       TEXT NOT NULL,
  verified          INTEGER NOT NULL,
  proof             TEXT NOT NULL,             -- 'appattest', 'playintegrity' or 'none'
  verdict           TEXT,                      -- JSON summary of the Play Integrity verdict
  week              TEXT NOT NULL,             -- Monday (UTC) of the week the game ended
  ended_at          INTEGER NOT NULL,
  created_at        INTEGER NOT NULL
);
CREATE INDEX scores_created ON scores (created_at);
CREATE INDEX scores_player ON scores (player_id);

-- Each player's best per board. board is 'all' or 'w:<Monday>' for the all-time and
-- weekly boards, with ':v' appended for the best *verified* score, so ?verified=only
-- can still show a player's best verified game when their overall best was unverified.
CREATE TABLE bests (
  board        TEXT NOT NULL,
  player_id    TEXT NOT NULL REFERENCES players (id) ON DELETE CASCADE,
  score        INTEGER NOT NULL,
  platform     TEXT NOT NULL,
  verified     INTEGER NOT NULL,
  achieved_at  INTEGER NOT NULL,
  PRIMARY KEY (board, player_id)
);
CREATE INDEX bests_rank ON bests (board, score DESC, achieved_at, player_id);
CREATE INDEX bests_player ON bests (player_id);

-- Nickname words the admin added on top of the built-in list (src/blocklist.ts).
CREATE TABLE blocklist (
  word        TEXT PRIMARY KEY,
  mode        TEXT NOT NULL DEFAULT 'contains',  -- 'contains' or 'token'
  created_at  INTEGER NOT NULL
);
