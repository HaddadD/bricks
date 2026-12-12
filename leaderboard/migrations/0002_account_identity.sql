-- 2026-12-06: a player is their Game Center or Google Play Games account (src/identity.ts),
-- not a nickname they picked. App Attest and Play Integrity are no longer used.

-- 'gc:<teamPlayerID>' or 'pg:<Play Games playerId>'. NULL only for players from before
-- this change, until their app signs in and claims them (POST /v1/players with playerId).
ALTER TABLE players ADD COLUMN identity TEXT;
CREATE UNIQUE INDEX players_identity ON players (identity);

-- 1 once the admin has renamed a player: sign-ins then leave the name alone.
ALTER TABLE players ADD COLUMN name_locked INTEGER NOT NULL DEFAULT 0;

-- attest_keys (App Attest keys) is no longer read or written. It stays, so the previous
-- version of the Worker can still be rolled back to; a later migration can drop it.
