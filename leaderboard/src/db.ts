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

// An account can have different IDs across storefront/test environments. Collapse
// exact aliases within one service for display only. Generated names, moderation
// overrides and legacy players aren't evidence of a shared alias.
const BOARD = `WITH members AS (
  SELECT b.player_id, p.nickname, b.score, b.platform, b.verified, b.achieved_at,
    FIRST_VALUE(b.player_id) OVER (
      PARTITION BY CASE
        WHEN p.identity IS NULL OR p.name_locked OR p.nickname GLOB 'Player [0-9][0-9][0-9][0-9]'
          THEN 'id:' || b.player_id
        ELSE substr(p.identity, 1, 3) || p.nickname END
      ORDER BY b.score DESC, b.achieved_at, b.player_id
    ) AS winner
  FROM bests b JOIN players p ON p.id = b.player_id
  WHERE b.board = ?1 AND p.hidden = 0
), ranked AS (
  SELECT *, RANK() OVER (ORDER BY score DESC) AS rank,
    ROW_NUMBER() OVER (ORDER BY score DESC, achieved_at, player_id) AS position
  FROM members WHERE player_id = winner
)`;
const MINE = `${BOARD}, mine AS (
  SELECT * FROM ranked WHERE player_id = (SELECT winner FROM members WHERE player_id = ?2)
)`;

interface Row {
  rank: number;
  nickname: string;
  score: number;
  platform: string;
  verified: number;
}

function entry(r: Row): Entry {
  return { rank: r.rank, nickname: r.nickname, score: r.score, platform: r.platform, verified: r.verified === 1 };
}

export async function top(db: D1Database, key: string, limit: number): Promise<Entry[]> {
  const { results } = await db.prepare(`${BOARD} SELECT * FROM ranked ORDER BY position LIMIT ?2`)
    .bind(key, limit).all<Row>();
  return results.map(entry);
}

export async function around(
  db: D1Database,
  key: string,
  playerId: string,
  count: number,
): Promise<{ me: Entry | null; entries: Entry[] }> {
  const { results } = await db.prepare(
    `${MINE} SELECT r.*, r.position = m.position AS self FROM ranked r CROSS JOIN mine m
     WHERE abs(r.position - m.position) <= ?3 ORDER BY r.position`,
  ).bind(key, playerId, count).all<Row & { self: number }>();
  const entries = results.map((r): Entry => r.self ? { ...entry(r), you: true } : entry(r));
  return { me: entries.find((e) => e.you) ?? null, entries };
}

export async function rankOf(db: D1Database, key: string, playerId: string): Promise<{ rank: number; score: number } | null> {
  return db.prepare(`${MINE} SELECT rank, score FROM mine`).bind(key, playerId).first<{ rank: number; score: number }>();
}

/** Removes the player and everything stored about them. */
export async function deletePlayer(db: D1Database, playerId: string): Promise<boolean> {
  const results = await db.batch([
    db.prepare("DELETE FROM bests WHERE player_id = ?").bind(playerId),
    db.prepare("DELETE FROM scores WHERE player_id = ?").bind(playerId),
    db.prepare("DELETE FROM players WHERE id = ?").bind(playerId),
  ]);
  return (results[2]?.meta.changes ?? 0) > 0;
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
