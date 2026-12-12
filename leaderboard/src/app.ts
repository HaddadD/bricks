// The BRICKS! leaderboard API. See README.md for the reference.

import { AttestError, verifyAttestation } from "./appattest";
import { fromBase64, randomId, safeEqual, toBase64 } from "./bytes";
import { BUILTIN_BLOCKLIST, type BlockMode } from "./blocklist";
import { CanonicalError, signedBytes } from "./canonical";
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
import { type AppEnv, type Deps, isPlatform, type Platform, truthy, unverifiedSettings } from "./env";
import { bad, CORS_HEADERS, errorResponse, HttpError, json, readJsonObject } from "./http";
import { checkShape, compile, findBlocked, placeholderName, validateNickname } from "./nickname";
import { implausible, VERIFIED_LIMITS, VERIFIED_SUBMIT_INTERVAL_SECONDS } from "./plausibility";
import { checkProof, enforcePolicy } from "./proof";
import { allowIp, type Bucket, limitFor } from "./ratelimit";
import { isWeekKey, weekOf } from "./week";

const CHALLENGE_TTL_SECONDS = 300;
/** Signed account requests (rename, delete) carry a timestamp that must be this fresh. */
const ACCOUNT_TS_WINDOW_MS = 5 * 60 * 1000;
const MAX_KEYS_PER_PLAYER = 20;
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

function signedOrBad(body: Record<string, unknown>): void {
  try {
    signedBytes(body);
  } catch (e) {
    if (e instanceof CanonicalError) throw bad(e.message);
    throw e;
  }
}

async function loadPlayer(c: Ctx, id: string) {
  if (!PLAYER_ID.test(id)) throw new HttpError(404, "unknown_player", "No such player.");
  const p = await c.env.DB.prepare(
    "SELECT id, nickname, hidden, last_submit_at FROM players WHERE id = ?",
  )
    .bind(id)
    .first<{ id: string; nickname: string; hidden: number; last_submit_at: number | null }>();
  if (!p) throw new HttpError(404, "unknown_player", "No such player. Register again.");
  return p;
}

async function nicknameOrThrow(c: Ctx, raw: unknown): Promise<string> {
  const r = validateNickname(raw, await extraMatchers(c.env.DB, c.deps.now()));
  if (!r.ok) {
    const message = {
      length: "Nicknames are 3 to 16 characters.",
      characters: "Nicknames use letters, digits, spaces, _ - and . only.",
      blocked: "That nickname isn't allowed.",
    }[r.reason];
    throw new HttpError(422, "invalid_nickname", message, { reason: r.reason });
  }
  return r.nickname;
}

/** Common checks for signed account requests (rename, delete). */
function accountBody(c: Ctx, body: Record<string, unknown>, id: string, action: string): Platform {
  if (body.action !== action) throw bad(`action must be "${action}".`);
  if (body.playerId !== id) throw bad("playerId in the body must match the URL.");
  const ts = int(body, "ts") * 1000;
  if (Math.abs(c.deps.now() - ts) > ACCOUNT_TS_WINDOW_MS) {
    throw bad("ts must be the current Unix time in seconds (within 5 minutes).");
  }
  signedOrBad(body);
  return platformOf(body);
}

// --- Players ---------------------------------------------------------------------------

const registerPlayer: Handler = async (c) => {
  const body = await readJsonObject(c.req);
  await limitIp(c, "register");
  const nickname = await nicknameOrThrow(c, body.nickname);
  const id = randomId(16);
  const now = c.deps.now();
  await c.env.DB.prepare("INSERT INTO players (id, nickname, created_at, updated_at) VALUES (?, ?, ?, ?)")
    .bind(id, nickname, now, now)
    .run();
  return json({ playerId: id, nickname }, 201);
};

const renamePlayer: Handler = async (c, { id }) => {
  const body = await readJsonObject(c.req);
  const platform = accountBody(c, body, id!, "rename");
  await limitIp(c, "account");
  await loadPlayer(c, id!);
  const nickname = await nicknameOrThrow(c, body.nickname);
  const outcome = await checkProof(c.env, c.deps, body, id!, platform);
  enforcePolicy(c.env, platform, outcome);
  await c.env.DB.prepare("UPDATE players SET nickname = ?, updated_at = ? WHERE id = ?")
    .bind(nickname, c.deps.now(), id)
    .run();
  return json({ playerId: id, nickname, verified: outcome.verified });
};

// Deleting needs the playerId (the player's credential) and, when a proof is sent, a valid
// one. It deliberately ignores REQUIRE_ATTESTATION: nobody should be unable to delete
// their data because their device can't attest.
const removePlayer: Handler = async (c, { id }) => {
  const body = await readJsonObject(c.req);
  const platform = accountBody(c, body, id!, "delete");
  await limitIp(c, "account");
  await loadPlayer(c, id!);
  await checkProof(c.env, c.deps, body, id!, platform);
  await deletePlayer(c.env.DB, id!);
  return json({ deleted: true });
};

// --- App Attest ------------------------------------------------------------------------

const attestChallenge: Handler = async (c) => {
  await limitIp(c, "attest");
  const challenge = randomId(32);
  await c.env.KV.put(`ch:${challenge}`, "1", { expirationTtl: CHALLENGE_TTL_SECONDS });
  return json({ challenge, expiresInSeconds: CHALLENGE_TTL_SECONDS });
};

const attestApple: Handler = async (c) => {
  const body = await readJsonObject(c.req);
  const playerId = str(body, "playerId");
  const keyIdRaw = str(body, "keyId");
  const challenge = str(body, "challenge", /^[A-Za-z0-9_-]{16,128}$/);
  const attestationB64 = str(body, "attestationObject");
  await limitIp(c, "attest");
  await loadPlayer(c, playerId);

  // One use only: burn the challenge before anything can fail.
  const chKey = `ch:${challenge}`;
  if (!(await c.env.KV.get(chKey))) {
    throw new HttpError(400, "invalid_challenge", "Unknown or expired challenge; request a new one.");
  }
  await c.env.KV.delete(chKey);

  let keyId: string;
  let attestationObject: Uint8Array;
  try {
    keyId = toBase64(fromBase64(keyIdRaw));
    attestationObject = fromBase64(attestationB64);
  } catch {
    throw bad("keyId and attestationObject must be base64.");
  }
  let result;
  try {
    result = await verifyAttestation({
      keyId,
      attestationObject,
      challenge,
      appId: c.env.APPLE_APP_ID,
      allowDevelopment: truthy(c.env.ALLOW_DEV_ATTESTATION),
      rootsPem: c.deps.appleRootsPem,
      now: new Date(c.deps.now()),
    });
  } catch (e) {
    if (e instanceof AttestError) throw new HttpError(401, "invalid_attestation", e.message);
    throw e;
  }

  const existing = await c.env.DB.prepare("SELECT player_id FROM attest_keys WHERE key_id = ?")
    .bind(keyId)
    .first<{ player_id: string }>();
  if (existing) throw new HttpError(409, "key_exists", "This key is already registered.");
  const count = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM attest_keys WHERE player_id = ?")
    .bind(playerId)
    .first<{ n: number }>();
  const now = c.deps.now();
  if ((count?.n ?? 0) >= MAX_KEYS_PER_PLAYER) {
    // Keys pile up (a reinstall, a key the device lost): the one used longest ago goes,
    // so a player is never locked out of posting.
    await c.env.DB.prepare(
      `DELETE FROM attest_keys WHERE key_id IN (SELECT key_id FROM attest_keys WHERE player_id = ?1
         ORDER BY last_used_at ASC, created_at ASC LIMIT ?2)`,
    )
      .bind(playerId, (count?.n ?? 0) - MAX_KEYS_PER_PLAYER + 1)
      .run();
  }
  await c.env.DB.prepare(
    `INSERT INTO attest_keys (key_id, player_id, public_key, counter, environment, created_at, last_used_at)
     VALUES (?, ?, ?, 0, ?, ?, ?)`,
  )
    .bind(keyId, playerId, toBase64(result.publicKey), result.environment, now, now)
    .run();
  return json({ keyId, environment: result.environment }, 201);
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
  const stats = {
    score: int(body, "score"),
    lines: int(body, "lines"),
    moves: int(body, "moves"),
    durationSeconds: int(body, "durationSeconds"),
    endedAtMs: int(body, "endedAt") * 1000,
  };
  signedOrBad(body);
  const now = c.deps.now();

  // The loosest (verified) limits first: nothing that fails them is worth a proof check.
  const why = implausible(stats, VERIFIED_LIMITS, now);
  if (why) throw new HttpError(422, "implausible", `Score rejected: ${why}.`, { reason: why });

  await limitIp(c, "scores");
  const player = await loadPlayer(c, playerId);

  // One submission per player per 5 s, enforced with a compare-and-set in D1 (KV is
  // eventually consistent and can't do this exactly).
  const prev = player.last_submit_at;
  if (prev !== null && now - prev < VERIFIED_SUBMIT_INTERVAL_SECONDS * 1000) {
    throw new HttpError(429, "too_soon", "One score every 5 seconds, please.", {
      retryAfter: Math.ceil((VERIFIED_SUBMIT_INTERVAL_SECONDS * 1000 - (now - prev)) / 1000),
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

  // A game that's turned away (bad proof, policy, duplicate) gives the slot back, so a
  // retry with a fresh key, or the next game in a device's queue, isn't held up by it.
  const release = () =>
    c.env.DB.prepare("UPDATE players SET last_submit_at = ?1 WHERE id = ?2 AND last_submit_at = ?3")
      .bind(prev, playerId, now)
      .run()
      .catch(() => undefined);
  let outcome: Awaited<ReturnType<typeof checkProof>>;
  try {
    outcome = await checkProof(c.env, c.deps, body, playerId, platform);
    enforcePolicy(c.env, platform, outcome);
  } catch (e) {
    if (e instanceof HttpError && (e.status === 401 || e.status === 403)) await release();
    throw e;
  }

  if (!outcome.verified) {
    const u = unverifiedSettings(c.env);
    if (prev !== null && now - prev < u.submitIntervalSeconds * 1000) {
      throw new HttpError(429, "too_soon", `Unverified scores: one every ${u.submitIntervalSeconds} seconds.`, {
        retryAfter: Math.ceil((u.submitIntervalSeconds * 1000 - (now - prev)) / 1000),
      });
    }
    const whyU = implausible(stats, u, now);
    if (whyU) throw new HttpError(422, "implausible", `Score rejected: ${whyU}.`, { reason: whyU });
  }

  const dup = await c.env.DB.prepare("SELECT 1 FROM scores WHERE game_id = ?").bind(gameId).first();
  if (dup) {
    await release();
    throw new HttpError(409, "duplicate_game", "This game was already submitted.");
  }

  const week = weekOf(stats.endedAtMs);
  const verified = outcome.verified ? 1 : 0;
  const best = (board: string) =>
    c.env.DB.prepare(BEST_UPSERT).bind(board, playerId, stats.score, platform, verified, now);
  const statements = [
    c.env.DB.prepare(
      `INSERT INTO scores (game_id, player_id, score, lines, moves, duration_seconds, platform,
         app_version, verified, proof, verdict, week, ended_at, created_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
    ).bind(
      gameId,
      playerId,
      stats.score,
      stats.lines,
      stats.moves,
      stats.durationSeconds,
      platform,
      appVersion,
      verified,
      outcome.kind,
      outcome.verdict ? JSON.stringify(outcome.verdict) : null,
      week,
      stats.endedAtMs,
      now,
    ),
    best("all"),
    best(`w:${week}`),
  ];
  if (verified) statements.push(best("all:v"), best(`w:${week}:v`));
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
      verified: outcome.verified,
      ...(outcome.note ? { reason: outcome.note } : {}),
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
       (SELECT COUNT(*) FROM attest_keys WHERE player_id = p.id) AS keys,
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
       s.proof, s.verdict, s.week, s.ended_at AS endedAt, s.created_at AS createdAt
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
// to give the player a neutral "Player 1234".
const adminRename: Handler = async (c, { id }) => {
  const body = await readJsonObject(c.req).catch(() => ({}) as Record<string, unknown>);
  let nickname = placeholderName();
  if (body.nickname !== undefined) {
    const r = checkShape(body.nickname);
    if (!r.ok) throw new HttpError(422, "invalid_nickname", "Malformed nickname.", { reason: r.reason });
    nickname = r.nickname;
  }
  const r = await c.env.DB.prepare("UPDATE players SET nickname = ?, updated_at = ? WHERE id = ?")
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
  route("POST", "/v1/players", registerPlayer),
  route("PATCH", "/v1/players/:id", renamePlayer),
  route("DELETE", "/v1/players/:id", removePlayer),
  route("POST", "/v1/attest/challenge", attestChallenge),
  route("POST", "/v1/attest/apple", attestApple),
  route("POST", "/v1/scores", submitScore),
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
    env.DB.prepare(`DELETE FROM attest_keys WHERE player_id IN (${idle})`).bind(idleCutoff),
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
