// The BRICKS! leaderboard API. See README.md for the reference.

import { randomId, safeEqual } from "./bytes";
import { BUILTIN_BLOCKLIST, type BlockMode } from "./blocklist";
import {
  around,
  boardKey,
  type BoardName,
  deletePlayer,
  extraMatchers,
  invalidateBlocklist,
  rankOf,
  top,
} from "./db";
import { type AppEnv, APPLE_PLATFORMS, bundleIds, type Deps, isPlatform, type Platform } from "./env";
import { bad, CORS_HEADERS, errorResponse, HttpError, json, readJsonObject } from "./http";
import {
  IdentityRejected,
  IdentityUnavailable,
  parseGameCenter,
  verifyGameCenter,
  verifyPlayGames,
} from "./identity";
import { checkShape, compile, findBlocked, nicknameFromAccount, placeholderName } from "./nickname";
import { implausible, LIMITS, SUBMIT_INTERVAL_SECONDS } from "./plausibility";
import { allowIp, type Bucket, limitFor } from "./ratelimit";
import { isWeekKey, weekOf } from "./week";

const BOARD_CACHE_SECONDS = 30;

const PLAYER_ID = /^[A-Za-z0-9_-]{22}$/;
const GAME_ID = /^[A-Za-z0-9-]{8,64}$/;
const APP_VERSION = /^[0-9A-Za-z.() _+-]{1,32}$/;

interface Ctx {
  req: Request;
  url: URL;
  env: AppEnv;
  deps: Deps;
  exec: ExecutionContext;
  ip: string;
}

type Handler = (c: Ctx, params: Record<string, string>) => Promise<Response>;

interface Route {
  method: string;
  pattern: RegExp;
  keys: string[];
  handler: Handler;
}

function route(method: string, path: string, handler: Handler): Route {
  const keys: string[] = [];
  const pattern = new RegExp(
    `^${path.replace(/:([a-zA-Z]+)/g, (_, k: string) => {
      keys.push(k);
      return "([^/]+)";
    })}/?$`,
  );
  return { method, pattern, keys, handler };
}

// --- Helpers ---------------------------------------------------------------------------

async function limitIp(c: Ctx, bucket: Bucket): Promise<void> {
  if (!(await allowIp(c.env.KV, c.ip, bucket, limitFor(bucket, c.env), c.deps.now()))) {
    throw new HttpError(429, "rate_limited", "Too many requests from this network; try again later.", {
      retryAfter: 3600 - (Math.floor(c.deps.now() / 1000) % 3600),
    });
  }
}

function int(body: Record<string, unknown>, key: string): number {
  const v = body[key];
  if (typeof v !== "number" || !Number.isSafeInteger(v)) throw bad(`${key} must be an integer.`);
  return v;
}

function str(body: Record<string, unknown>, key: string, re?: RegExp): string {
  const v = body[key];
  if (typeof v !== "string" || (re && !re.test(v))) throw bad(`${key} is missing or malformed.`);
  return v;
}

function platformOf(body: Record<string, unknown>): Platform {
  const p = body.platform;
  if (!isPlatform(p)) throw bad("platform must be one of ios, ipados, macos, tvos, visionos, watchos, android.");
  return p;
}

async function loadPlayer(c: Ctx, id: string) {
  if (!PLAYER_ID.test(id)) throw new HttpError(404, "unknown_player", "No such player.");
  const p = await c.env.DB.prepare(
    "SELECT id, nickname, hidden, last_submit_at, identity FROM players WHERE id = ?",
  )
    .bind(id)
    .first<{ id: string; nickname: string; hidden: number; last_submit_at: number | null; identity: string | null }>();
  if (!p) throw new HttpError(404, "unknown_player", "No such player. Register again.");
  return p;
}

// --- Players ---------------------------------------------------------------------------

/** Checks the identity proof with Apple or Google: 'gc:<teamPlayerID>' or 'pg:<playerId>', and the account's name. */
async function accountOf(c: Ctx, body: Record<string, unknown>, platform: Platform) {
  const identity = body.identity;
  if (typeof identity !== "object" || identity === null || Array.isArray(identity)) {
    throw bad("identity is required: a Game Center or Play Games sign-in.");
  }
  const p = identity as Record<string, unknown>;
  try {
    if (p.kind === "gamecenter") {
      if (!APPLE_PLATFORMS.includes(platform)) throw bad("Game Center is for Apple platforms.");
      const id = await verifyGameCenter(parseGameCenter(p), {
        bundleIds: bundleIds(c.env),
        fetch: c.deps.fetch,
        now: c.deps.now(),
      });
      return { key: `gc:${id}`, name: body.nickname };
    }
    if (p.kind === "playgames") {
      if (platform !== "android") throw bad("Play Games is for Android.");
      if (typeof p.authCode !== "string" || p.authCode.length === 0 || p.authCode.length > 2048) {
        throw bad("identity.authCode is required.");
      }
      const me = await verifyPlayGames(p.authCode, {
        clientId: c.env.GOOGLE_WEB_CLIENT_ID,
        clientSecret: c.env.GOOGLE_WEB_CLIENT_SECRET,
        fetch: c.deps.fetch,
      });
      return { key: `pg:${me.playerId}`, name: me.displayName };
    }
  } catch (e) {
    if (e instanceof IdentityRejected) throw new HttpError(401, "invalid_identity", e.message);
    if (e instanceof IdentityUnavailable) {
      console.warn(`identity unavailable: ${e.message}`);
      throw new HttpError(503, "identity_unavailable", "Couldn't check the sign-in right now; try again later.");
    }
    throw e;
  }
  throw bad('identity.kind must be "gamecenter" or "playgames".');
}

// Signing in is the only way onto the board: the app calls it whenever Game Center or Play
// Games says the player is signed in. The first sign-in makes the player (or claims the
// one the app made before accounts, when it sends that playerId); later ones return the
// same player and follow any change to their account name.
const signIn: Handler = async (c) => {
  const body = await readJsonObject(c.req);
  const platform = platformOf(body);
  await limitIp(c, "signin");
  const account = await accountOf(c, body, platform);
  const nickname = await nicknameFromAccount(account.name, account.key, await extraMatchers(c.env.DB, c.deps.now()));
  const now = c.deps.now();
  const db = c.env.DB;

  const existing = async () =>
    db
      .prepare("SELECT id, nickname, name_locked FROM players WHERE identity = ?")
      .bind(account.key)
      .first<{ id: string; nickname: string; name_locked: number }>();
  const known = await existing();
  if (known) {
    if (!known.name_locked && known.nickname !== nickname) {
      await db.prepare("UPDATE players SET nickname = ?, updated_at = ? WHERE id = ?").bind(nickname, now, known.id).run();
    }
    return json({ playerId: known.id, nickname: known.name_locked ? known.nickname : nickname });
  }

  // A player from before accounts: take them over, scores and all, if nobody has.
  const legacy = body.playerId;
  if (typeof legacy === "string" && PLAYER_ID.test(legacy)) {
    try {
      const r = await db
        .prepare(
          `UPDATE players SET identity = ?1, nickname = CASE WHEN name_locked THEN nickname ELSE ?2 END,
             updated_at = ?3 WHERE id = ?4 AND identity IS NULL`,
        )
        .bind(account.key, nickname, now, legacy)
        .run();
      if (r.meta.changes) {
        const row = await existing();
        return json({ playerId: legacy, nickname: row?.nickname ?? nickname });
      }
    } catch (e) {
      if (!/UNIQUE/i.test(String((e as Error).message))) throw e;
    }
  }

  const id = randomId(16);
  try {
    await db
      .prepare("INSERT INTO players (id, nickname, identity, created_at, updated_at) VALUES (?, ?, ?, ?, ?)")
      .bind(id, nickname, account.key, now, now)
      .run();
  } catch (e) {
    // Two devices signing in at once: the other one made the player.
    if (!/UNIQUE/i.test(String((e as Error).message))) throw e;
    const row = await existing();
    if (!row) throw e;
    return json({ playerId: row.id, nickname: row.nickname });
  }
  return json({ playerId: id, nickname });
};

// --- Scores ----------------------------------------------------------------------------

const BEST_UPSERT = `INSERT INTO bests (board, player_id, score, platform, verified, achieved_at)
  VALUES (?1, ?2, ?3, ?4, ?5, ?6)
  ON CONFLICT (board, player_id) DO UPDATE SET
    score = excluded.score, platform = excluded.platform,
    verified = excluded.verified, achieved_at = excluded.achieved_at
  WHERE excluded.score > bests.score
     OR (excluded.score = bests.score AND excluded.verified > bests.verified)`;

const submitScore: Handler = async (c) => {
  const body = await readJsonObject(c.req);
  const playerId = str(body, "playerId");
  const platform = platformOf(body);
  const appVersion = str(body, "appVersion", APP_VERSION);
  const gameId = str(body, "gameId", GAME_ID);
  const progress = c.url.pathname === "/v1/progress";
  const stats = {
    score: int(body, "score"),
    lines: int(body, "lines"),
    moves: int(body, "moves"),
    durationSeconds: int(body, "durationSeconds"),
    endedAtMs: int(body, progress ? "savedAt" : "endedAt") * 1000,
  };
  const now = c.deps.now();

  const why = implausible(stats, LIMITS, now);
  if (why) throw new HttpError(422, "implausible", `Score rejected: ${why}.`, { reason: why });

  await limitIp(c, "scores");
  const player = await loadPlayer(c, playerId);
  // Only players signed in to Game Center or Play Games post: one from before accounts
  // must sign in (which claims it) first.
  if (!player.identity) {
    throw new HttpError(403, "signin_required", "Sign in to Game Center or Play Games to post scores.");
  }

  // One submission per player per 5 s, enforced with a compare-and-set in D1 (KV is
  // eventually consistent and can't do this exactly).
  const prev = player.last_submit_at;
  if (prev !== null && now - prev < SUBMIT_INTERVAL_SECONDS * 1000) {
    throw new HttpError(429, "too_soon", "One score every 5 seconds, please.", {
      retryAfter: Math.ceil((SUBMIT_INTERVAL_SECONDS * 1000 - (now - prev)) / 1000),
    });
  }
  const claimed = await c.env.DB.prepare(
    "UPDATE players SET last_submit_at = ?1 WHERE id = ?2 AND last_submit_at IS ?3",
  )
    .bind(now, playerId, prev)
    .run();
  if (!claimed.meta.changes) {
    throw new HttpError(429, "too_soon", "One score every 5 seconds, please.", { retryAfter: 5 });
  }

  // A duplicate gives the slot back, so the next game in a device's queue isn't held up.
  const release = () =>
    c.env.DB.prepare("UPDATE players SET last_submit_at = ?1 WHERE id = ?2 AND last_submit_at = ?3")
      .bind(prev, playerId, now)
      .run()
      .catch(() => undefined);
  const week = weekOf(stats.endedAtMs);
  // Every game is from a signed-in account now, so every one counts as verified; the ':v'
  // boards stay for clients that ask for ?verified=only.
  const best = (board: string) =>
    c.env.DB.prepare(BEST_UPSERT).bind(board, playerId, stats.score, platform, 1, now);
  // D1 rolls back the entire batch on a unique constraint violation. Only the
  // owner may replace a live snapshot. A final submission always closes it,
  // even after an undo or if the device clock changed during handoff.
  const statements = [
    c.env.DB.prepare(
      `DELETE FROM scores WHERE game_id = ? AND player_id = ? AND in_progress = 1
       AND (? = 0 OR (ended_at < ? AND moves <= ?))`,
    ).bind(gameId, playerId, Number(progress), stats.endedAtMs, stats.moves),
    c.env.DB.prepare(
      `INSERT INTO scores (game_id, player_id, score, lines, moves, duration_seconds, platform,
         app_version, verified, proof, verdict, week, ended_at, created_at, in_progress)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, NULL, ?, ?, ?, ?)`,
    ).bind(
      gameId,
      playerId,
      stats.score,
      stats.lines,
      stats.moves,
      stats.durationSeconds,
      platform,
      appVersion,
      player.identity.startsWith("gc:") ? "gamecenter" : "playgames",
      week,
      stats.endedAtMs,
      now,
      Number(progress),
    ),
    best("all"),
    best(`w:${week}`),
    best("all:v"),
    best(`w:${week}:v`),
  ];
  try {
    await c.env.DB.batch(statements);
  } catch (e) {
    if (/UNIQUE/i.test(String((e as Error).message))) {
      await release();
      throw new HttpError(409, "duplicate_game", "This game was already submitted.");
    }
    throw e;
  }

  const [alltime, weekly] = await Promise.all([
    rankOf(c.env.DB, "all", playerId),
    rankOf(c.env.DB, `w:${week}`, playerId),
  ]);
  return json(
    {
      accepted: true,
      verified: true,
      week,
      alltime: alltime && { rank: alltime.rank, best: alltime.score },
      weekly: weekly && { rank: weekly.rank, best: weekly.score },
    },
    201,
  );
};

// --- Boards ----------------------------------------------------------------------------

function boardParams(c: Ctx, board: string | undefined) {
  if (board !== "alltime" && board !== "weekly") throw new HttpError(404, "unknown_board", "Boards are alltime and weekly.");
  const v = c.url.searchParams.get("verified") ?? "all";
  if (v !== "all" && v !== "only") throw bad("verified must be all or only.");
  let week = weekOf(c.deps.now());
  const w = c.url.searchParams.get("week");
  if (board === "weekly" && w) {
    if (!isWeekKey(w) || w > week) throw bad("week must be a Monday (YYYY-MM-DD) that has started.");
    week = w;
  }
  const name = board as BoardName;
  return {
    name,
    week,
    verified: v,
    key: boardKey(name, week, v === "only"),
    head: { board: name, ...(name === "weekly" ? { week } : {}), verified: v },
  };
}

function boundedInt(c: Ctx, name: string, dflt: number, min: number, max: number): number {
  const raw = c.url.searchParams.get(name);
  if (raw === null) return dflt;
  const n = Number(raw);
  if (!Number.isInteger(n) || n < min || n > max) throw bad(`${name} must be an integer from ${min} to ${max}.`);
  return n;
}

/** Serves a public GET from the Cache API for 30 s. The key includes the resolved board,
 *  so a weekly board's cache turns over at Monday 00:00 UTC rather than up to 30 s later. */
async function cached(c: Ctx, board: string, build: () => Promise<Response>): Promise<Response> {
  const params = [...c.url.searchParams.entries(), ["_board", board] as [string, string]].sort(([a], [b]) =>
    a < b ? -1 : a > b ? 1 : 0,
  );
  const key = new Request(`${c.url.origin}${c.url.pathname}?${new URLSearchParams(params)}`, { method: "GET" });
  const cache = (caches as unknown as { default: Cache }).default;
  const hit = await cache.match(key).catch(() => undefined);
  if (hit) {
    const res = new Response(hit.body, hit);
    res.headers.set("x-cache", "HIT");
    return res;
  }
  const res = await build();
  res.headers.set("cache-control", `public, max-age=${BOARD_CACHE_SECONDS}`);
  for (const [k, v] of Object.entries(CORS_HEADERS)) res.headers.set(k, v);
  c.exec.waitUntil(cache.put(key, res.clone()).catch(() => undefined));
  res.headers.set("x-cache", "MISS");
  return res;
}

const getBoard: Handler = async (c, { board }) => {
  const p = boardParams(c, board);
  const limit = boundedInt(c, "limit", 100, 1, 100);
  return cached(c, p.key, async () => json({ ...p.head, entries: await top(c.env.DB, p.key, limit) }));
};

const getAround: Handler = async (c, { board, playerId }) => {
  const p = boardParams(c, board);
  const count = boundedInt(c, "count", 5, 0, 25);
  if (!PLAYER_ID.test(playerId!)) throw new HttpError(404, "unknown_player", "No such player.");
  // Personal and read straight after posting, so never cached.
  return json({ ...p.head, ...(await around(c.env.DB, p.key, playerId!, count)) }, 200, {
    ...CORS_HEADERS,
    "cache-control": "no-store",
  });
};

// --- Admin -----------------------------------------------------------------------------

async function requireAdmin(c: Ctx): Promise<void> {
  const token = c.env.ADMIN_TOKEN;
  if (!token) throw new HttpError(503, "admin_disabled", "ADMIN_TOKEN is not set.");
  const auth = c.req.headers.get("authorization") ?? "";
  const m = /^Bearer (.+)$/.exec(auth);
  if (!m || !(await safeEqual(m[1]!, token))) throw new HttpError(401, "unauthorized", "Bad admin token.");
}

const admin =
  (h: Handler): Handler =>
  async (c, params) => {
    await requireAdmin(c);
    return h(c, params);
  };

const adminPlayers: Handler = async (c) => {
  const limit = boundedInt(c, "limit", 50, 1, 500);
  const q = c.url.searchParams.get("q");
  const { results } = await c.env.DB.prepare(
    `SELECT p.id AS playerId, p.nickname, p.hidden, p.created_at AS createdAt, p.updated_at AS updatedAt,
       p.last_submit_at AS lastSubmitAt,
       (SELECT score FROM bests WHERE board = 'all' AND player_id = p.id) AS best,
       CASE substr(p.identity, 1, 3) WHEN 'gc:' THEN 'gamecenter' WHEN 'pg:' THEN 'playgames' END AS account,
       p.name_locked AS nameLocked,
       (SELECT COUNT(*) FROM scores WHERE player_id = p.id) AS games
     FROM players p
     WHERE (?1 IS NULL OR p.nickname LIKE '%' || ?1 || '%' OR p.id = ?1)
     ORDER BY COALESCE(p.last_submit_at, p.created_at) DESC LIMIT ?2`,
  )
    .bind(q, limit)
    .all();
  return json({ players: results });
};

const adminScores: Handler = async (c) => {
  const limit = boundedInt(c, "limit", 50, 1, 500);
  const player = c.url.searchParams.get("player");
  const { results } = await c.env.DB.prepare(
    `SELECT s.id, s.game_id AS gameId, s.player_id AS playerId, p.nickname, s.score, s.lines, s.moves,
       s.duration_seconds AS durationSeconds, s.platform, s.app_version AS appVersion, s.verified,
       s.proof, s.verdict, s.in_progress AS inProgress, s.week, s.ended_at AS endedAt, s.created_at AS createdAt
     FROM scores s JOIN players p ON p.id = s.player_id
     WHERE (?1 IS NULL OR s.player_id = ?1)
     ORDER BY s.created_at DESC LIMIT ?2`,
  )
    .bind(player, limit)
    .all();
  return json({ scores: results });
};

const adminHide =
  (hidden: 0 | 1): Handler =>
  async (c, { id }) => {
    const r = await c.env.DB.prepare("UPDATE players SET hidden = ? WHERE id = ?").bind(hidden, id).run();
    if (!r.meta.changes) throw new HttpError(404, "unknown_player", "No such player.");
    return json({ playerId: id, hidden: hidden === 1 });
  };

// The admin may set any well-formed name (the blocklist doesn't apply to them), or omit it
// to give the player a neutral "Player 1234". Either way it sticks.
const adminRename: Handler = async (c, { id }) => {
  const body = await readJsonObject(c.req).catch(() => ({}) as Record<string, unknown>);
  let nickname = placeholderName();
  if (body.nickname !== undefined) {
    const r = checkShape(body.nickname);
    if (!r.ok) throw new HttpError(422, "invalid_nickname", "Malformed nickname.", { reason: r.reason });
    nickname = r.nickname;
  }
  // Locked, so the player's next sign-in doesn't put their account name back.
  const r = await c.env.DB.prepare("UPDATE players SET nickname = ?, name_locked = 1, updated_at = ? WHERE id = ?")
    .bind(nickname, c.deps.now(), id)
    .run();
  if (!r.meta.changes) throw new HttpError(404, "unknown_player", "No such player.");
  return json({ playerId: id, nickname });
};

const adminDelete: Handler = async (c, { id }) => {
  if (!(await deletePlayer(c.env.DB, id!))) throw new HttpError(404, "unknown_player", "No such player.");
  return json({ deleted: true });
};

const adminBlocklist: Handler = async (c) => {
  const { results } = await c.env.DB.prepare(
    "SELECT word, mode, created_at AS createdAt FROM blocklist ORDER BY word",
  ).all();
  return json({ builtin: BUILTIN_BLOCKLIST.length, words: results });
};

// Adding a word also renames every current player whose name it catches.
const adminBlock: Handler = async (c) => {
  const body = await readJsonObject(c.req);
  const word = typeof body.word === "string" ? body.word.normalize("NFKC").trim().toLowerCase() : "";
  const mode = (body.mode ?? "contains") as BlockMode;
  if (!word || word.length > 64) throw bad("word is required (at most 64 characters).");
  if (mode !== "contains" && mode !== "token") throw bad("mode must be contains or token.");
  const matchers = compile([{ word, mode }]);
  if (matchers.length === 0) throw bad("word has no letters or digits.");
  await c.env.DB.prepare(
    "INSERT INTO blocklist (word, mode, created_at) VALUES (?, ?, ?) ON CONFLICT (word) DO UPDATE SET mode = excluded.mode",
  )
    .bind(word, mode, c.deps.now())
    .run();
  invalidateBlocklist();

  const renamed: Array<{ playerId: string; from: string; to: string }> = [];
  if (body.renameExisting !== false) {
    const { results } = await c.env.DB.prepare("SELECT id, nickname FROM players").all<{ id: string; nickname: string }>();
    const now = c.deps.now();
    const updates: D1PreparedStatement[] = [];
    for (const p of results) {
      if (findBlocked(p.nickname, matchers)?.word === word) {
        const to = placeholderName();
        renamed.push({ playerId: p.id, from: p.nickname, to });
        updates.push(
          c.env.DB.prepare("UPDATE players SET nickname = ?, updated_at = ? WHERE id = ?").bind(to, now, p.id),
        );
      }
    }
    if (updates.length) await c.env.DB.batch(updates);
  }
  return json({ word, mode, renamed }, 201);
};

const adminUnblock: Handler = async (c, { word }) => {
  const w = word!.normalize("NFKC").trim().toLowerCase();
  const r = await c.env.DB.prepare("DELETE FROM blocklist WHERE word = ?").bind(w).run();
  invalidateBlocklist();
  if (!r.meta.changes) throw new HttpError(404, "unknown_word", "That word isn't on the admin list.");
  return json({ word: w, removed: true });
};

// --- Routing ---------------------------------------------------------------------------

const ROUTES: Route[] = [
  route("POST", "/v1/players", signIn),
  route("POST", "/v1/scores", submitScore),
  route("POST", "/v1/progress", submitScore),
  route("GET", "/v1/boards/:board", getBoard),
  route("GET", "/v1/boards/:board/around/:playerId", getAround),
  route("GET", "/v1/admin/players", admin(adminPlayers)),
  route("GET", "/v1/admin/scores", admin(adminScores)),
  route("POST", "/v1/admin/players/:id/hide", admin(adminHide(1))),
  route("POST", "/v1/admin/players/:id/unhide", admin(adminHide(0))),
  route("POST", "/v1/admin/players/:id/rename", admin(adminRename)),
  route("DELETE", "/v1/admin/players/:id", admin(adminDelete)),
  route("GET", "/v1/admin/blocklist", admin(adminBlocklist)),
  route("POST", "/v1/admin/blocklist", admin(adminBlock)),
  route("DELETE", "/v1/admin/blocklist/:word", admin(adminUnblock)),
];

async function dispatch(c: Ctx): Promise<Response> {
  const { method } = c.req;
  if (method === "OPTIONS") return new Response(null, { status: 204, headers: CORS_HEADERS });
  if (c.url.pathname === "/" && method === "GET") {
    return json({ name: "BRICKS! leaderboard", api: "v1" }, 200, CORS_HEADERS);
  }
  let pathMatched = false;
  for (const r of ROUTES) {
    const m = r.pattern.exec(c.url.pathname);
    if (!m) continue;
    pathMatched = true;
    if (r.method !== method) continue;
    const params: Record<string, string> = {};
    try {
      r.keys.forEach((k, i) => {
        params[k] = decodeURIComponent(m[i + 1]!);
      });
    } catch {
      throw bad("Malformed URL.");
    }
    return r.handler(c, params);
  }
  if (pathMatched) throw new HttpError(405, "method_not_allowed", "Method not allowed.");
  throw new HttpError(404, "not_found", "Not found.");
}

// --- Housekeeping ----------------------------------------------------------------------

const DAY_MS = 24 * 3600 * 1000;
export const RETENTION = {
  weeklyBoardsWeeks: 12,
  scoresDays: 90,
  playersWithoutScoresDays: 30,
};

export async function housekeeping(env: AppEnv, nowMs: number): Promise<void> {
  const oldestWeek = weekOf(nowMs - RETENTION.weeklyBoardsWeeks * 7 * DAY_MS);
  const idleCutoff = nowMs - RETENTION.playersWithoutScoresDays * DAY_MS;
  const idle = `SELECT id FROM players WHERE created_at < ?1
    AND NOT EXISTS (SELECT 1 FROM bests WHERE player_id = players.id)
    AND NOT EXISTS (SELECT 1 FROM scores WHERE player_id = players.id)`;
  await env.DB.batch([
    env.DB.prepare("DELETE FROM bests WHERE board LIKE 'w:%' AND substr(board, 3, 10) < ?").bind(oldestWeek),
    env.DB.prepare("DELETE FROM scores WHERE created_at < ?").bind(nowMs - RETENTION.scoresDays * DAY_MS),
    env.DB.prepare(`DELETE FROM players WHERE id IN (${idle})`).bind(idleCutoff),
  ]);
}

// --- Entry point -----------------------------------------------------------------------

export function createApp(deps: Deps) {
  return {
    async fetch(req: Request, env: AppEnv, exec: ExecutionContext): Promise<Response> {
      const url = new URL(req.url);
      const ip = req.headers.get("cf-connecting-ip") ?? "unknown";
      const c: Ctx = { req, url, env, deps, exec, ip };
      try {
        const res = await dispatch(c);
        return res;
      } catch (e) {
        const err =
          e instanceof HttpError
            ? e
            : (console.error(`unhandled: ${(e as Error)?.stack ?? e}`),
              new HttpError(500, "internal", "Something went wrong."));
        const res = errorResponse(err);
        if (req.method === "GET") for (const [k, v] of Object.entries(CORS_HEADERS)) res.headers.set(k, v);
        return res;
      }
    },
    async scheduled(_ctrl: ScheduledController, env: AppEnv, exec: ExecutionContext): Promise<void> {
      exec.waitUntil(housekeeping(env, deps.now()));
    },
  };
}
