// Queries shared between routes.

import type { BlockMode } from "./blocklist";
import { compile, type Matcher } from "./nickname";

export type BoardName = "alltime" | "weekly";

/** Row key in `bests`: 'all' or 'w:<Monday>', plus ':v' for the verified-only board. */
export function boardKey(board: BoardName, week: string, verifiedOnly: boolean): string {
  return (board === "alltime" ? "all" : `w:${week}`) + (verifiedOnly ? ":v" : "");
}

export interface Entry {
  rank: number;
  nickname: string;
  score: number;
  platform: string;
  verified: boolean;
  you?: true;
}

interface Row {
  player_id: string;
  nickname: string;
  score: number;
  platform: string;
  verified: number;
  achieved_at: number;
}

const VISIBLE = "FROM bests b JOIN players p ON p.id = b.player_id WHERE b.board = ?1 AND p.hidden = 0";

/** An entry plus the player it belongs to, which never leaves the server. */
interface Ranked {
  playerId: string;
  entry: Entry;
}

/**
 * Entries in board order, ranked by score with ties sharing a rank (1, 2, 2, 4); tied
 * players are listed in the order they got there.
 */
async function ranked(db: D1Database, key: string, offset: number, limit: number): Promise<Ranked[]> {
  const { results } = await db
    .prepare(
      `SELECT b.player_id, p.nickname, b.score, b.platform, b.verified, b.achieved_at ${VISIBLE}
       ORDER BY b.score DESC, b.achieved_at ASC, b.player_id ASC LIMIT ?2 OFFSET ?3`,
    )
    .bind(key, limit, offset)
    .all<Row>();
  if (results.length === 0) return [];
  let rank = 1;
  if (offset > 0) {
    const above = await db
      .prepare(`SELECT COUNT(*) AS n ${VISIBLE} AND b.score > ?2`)
      .bind(key, results[0]!.score)
      .first<{ n: number }>();
    rank = (above?.n ?? 0) + 1;
  }
  return results.map((r, i) => {
    if (i > 0 && r.score !== results[i - 1]!.score) rank = offset + i + 1;
    return {
      playerId: r.player_id,
      entry: { rank, nickname: r.nickname, score: r.score, platform: r.platform, verified: r.verified === 1 },
    };
  });
}

export async function top(db: D1Database, key: string, limit: number): Promise<Entry[]> {
  return (await ranked(db, key, 0, limit)).map((r) => r.entry);
}

/** The player's entry with `count` entries either side; me is null when they aren't on it. */
export async function around(
  db: D1Database,
  key: string,
  playerId: string,
  count: number,
): Promise<{ me: Entry | null; entries: Entry[] }> {
  const me = await db
    .prepare(`SELECT b.score, b.achieved_at ${VISIBLE} AND b.player_id = ?2`)
    .bind(key, playerId)
    .first<{ score: number; achieved_at: number }>();
  if (!me) return { me: null, entries: [] };
  const pos = await db
    .prepare(
      `SELECT COUNT(*) AS n ${VISIBLE} AND (b.score > ?2 OR (b.score = ?2 AND
         (b.achieved_at < ?3 OR (b.achieved_at = ?3 AND b.player_id < ?4))))`,
    )
    .bind(key, me.score, me.achieved_at, playerId)
    .first<{ n: number }>();
  const position = pos?.n ?? 0;
  const offset = Math.max(0, position - count);
  const list = await ranked(db, key, offset, position - offset + 1 + count);
  let mine: Entry | null = null;
  const out = list.map((r) => {
    if (r.playerId !== playerId) return r.entry;
    mine = { ...r.entry, you: true };
    return mine;
  });
  return { me: mine, entries: out };
}

/** The player's rank on a board, or null if they have no entry or are hidden. */
export async function rankOf(db: D1Database, key: string, playerId: string): Promise<{ rank: number; score: number } | null> {
  const me = await db
    .prepare(`SELECT b.score ${VISIBLE} AND b.player_id = ?2`)
    .bind(key, playerId)
    .first<{ score: number }>();
  if (!me) return null;
  const above = await db
    .prepare(`SELECT COUNT(*) AS n ${VISIBLE} AND b.score > ?2`)
    .bind(key, me.score)
    .first<{ n: number }>();
  return { rank: (above?.n ?? 0) + 1, score: me.score };
}

/** Removes the player and everything stored about them. */
export async function deletePlayer(db: D1Database, playerId: string): Promise<boolean> {
  const results = await db.batch([
    db.prepare("DELETE FROM bests WHERE player_id = ?").bind(playerId),
    db.prepare("DELETE FROM scores WHERE player_id = ?").bind(playerId),
    db.prepare("DELETE FROM attest_keys WHERE player_id = ?").bind(playerId),
    db.prepare("DELETE FROM players WHERE id = ?").bind(playerId),
  ]);
  return (results[3]?.meta.changes ?? 0) > 0;
}

// --- Admin blocklist words, cached briefly per isolate --------------------------------

let extraCache: { at: number; matchers: Matcher[] } | null = null;
const EXTRA_TTL_MS = 60_000;

export function invalidateBlocklist(): void {
  extraCache = null;
}

export async function extraMatchers(db: D1Database, nowMs: number): Promise<Matcher[]> {
  if (extraCache && nowMs - extraCache.at < EXTRA_TTL_MS) return extraCache.matchers;
  const { results } = await db.prepare("SELECT word, mode FROM blocklist").all<{ word: string; mode: BlockMode }>();
  const matchers = compile(results);
  extraCache = { at: nowMs, matchers };
  return matchers;
}
