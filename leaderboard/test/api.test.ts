import { env } from "cloudflare:test";
import { beforeEach, describe, expect, it } from "vitest";
import { housekeeping } from "../src/app";
import type { AppEnv } from "../src/env";
import { GC_REDIRECT_URL } from "./fake-google";
import { type Harness, harness, resetStorage, T0 } from "./helpers";

const DB = () => (env as unknown as AppEnv).DB;
const count = async (sql: string, ...args: unknown[]) =>
  (await DB().prepare(sql).bind(...args).first<{ n: number }>())!.n;
const SEC = 1000;

beforeEach(resetStorage);

describe("signing in with Game Center", () => {
  it("makes a player named after the alias, and the same player next time", async () => {
    const h = await harness();
    const r = await h.signInApple("T:_abc123", "  Brick   Layer ");
    expect(r).toMatchObject({ status: 200, body: { nickname: "Brick Layer" } });
    expect(r.body.playerId).toMatch(/^[A-Za-z0-9_-]{22}$/);
    h.now += 3600 * SEC;
    const again = await h.signInApple("T:_abc123", "Brick Layer");
    expect(again.body.playerId).toBe(r.body.playerId);
    expect(await count("SELECT COUNT(*) AS n FROM players")).toBe(1);
    expect(await DB().prepare("SELECT identity FROM players").first()).toEqual({ identity: "gc:T:_abc123" });
  });

  it("follows a changed alias", async () => {
    const h = await harness();
    const id = (await h.signInApple("T:_rename", "Old Alias")).body.playerId;
    const r = await h.signInApple("T:_rename", "New Alias");
    expect(r.body).toEqual({ playerId: id, nickname: "New Alias" });
  });

  it("gives an unusable or rude alias a steady Player ####", async () => {
    const h = await harness();
    const a = (await h.signInApple("T:_rude", "Sh1t Head")).body.nickname;
    expect(a).toMatch(/^Player \d{4}$/);
    expect((await h.signInApple("T:_rude", "😀")).body.nickname).toBe(a);
    expect((await h.signInApple("T:_star", "★Star★Player★")).body.nickname).toBe("StarPlayer");
  });

  it("takes the Watch app's bundle ID too", async () => {
    const h = await harness();
    const identity = await h.services.gameCenter("T:_watch", { now: h.now, bundleId: "ca.wilsonlam.bricks.watchkitapp" });
    const r = await h.call("POST", "/v1/players", { platform: "watchos", identity, nickname: "Wrist" });
    expect(r.status).toBe(200);
  });

  it("turns away signatures that don't check out", async () => {
    const h = await harness();
    const good = await h.services.gameCenter("T:_victim", { now: h.now });
    const post = (identity: unknown, platform = "ios") => h.call("POST", "/v1/players", { platform, identity, nickname: "X Y Z" });
    // Someone else's signature with my ID in it.
    expect(await post({ ...good, teamPlayerId: "T:_attacker" })).toMatchObject({ status: 401, body: { error: "invalid_identity" } });
    expect((await post({ ...good, salt: "AAAA" })).status).toBe(401);
    expect((await post(await h.services.gameCenter("T:_x", { now: h.now, bundleId: "com.other.game" }))).body.message).toMatch(/bundleId/);
    expect((await post(await h.services.gameCenter("T:_x", { now: h.now - 2 * 3600 * SEC }))).body.message).toMatch(/too old/);
    expect((await post(await h.services.gameCenter("T:_x", { now: h.now, key: h.services.otherKey }))).status).toBe(401);
    expect((await post(await h.services.gameCenter("T:_x", { now: h.now, url: "https://evil.example/apple.com.cer" }))).body.message).toMatch(/apple.com/);
    expect((await post(await h.services.gameCenter("T:_x", { now: h.now, url: "https://static.gc.apple.com/public-key/nope.cer" }))).status).toBe(401);
    // A redirect isn't followed: only the address that was checked is trusted.
    expect((await post(await h.services.gameCenter("T:_x", { now: h.now, url: GC_REDIRECT_URL }))).body.message).toMatch(/redirect/);
    // Game Center is for Apple devices.
    expect((await post(good, "android")).status).toBe(400);
    expect(await count("SELECT COUNT(*) AS n FROM players")).toBe(0);
  });

  it("fetches Apple's certificate once", async () => {
    const h = await harness();
    const before = h.services.certFetches;
    await h.register();
    await h.register();
    expect(h.services.certFetches - before).toBe(1);
  });

  it("refuses a sign-in without an identity", async () => {
    const h = await harness();
    expect(await h.call("POST", "/v1/players", { platform: "ios", nickname: "Old App" })).toMatchObject({
      status: 400,
      body: { error: "bad_request" },
    });
    expect((await h.call("POST", "/v1/players", { platform: "ios", identity: { kind: "facebook" } })).status).toBe(400);
    expect((await h.call("POST", "/v1/players", "not json")).status).toBe(400);
  });
});

describe("signing in with Play Games", () => {
  it("makes a player named after the gamer name Google gives", async () => {
    const h = await harness();
    const r = await h.signInAndroid("g12345", "DroidMaster");
    expect(r).toMatchObject({ status: 200, body: { nickname: "DroidMaster" } });
    const again = await h.signInAndroid("g12345", "DroidMaster2");
    expect(again.body).toEqual({ playerId: r.body.playerId, nickname: "DroidMaster2" });
    expect(await DB().prepare("SELECT identity FROM players").first()).toEqual({ identity: "pg:g12345" });
  });

  it("turns away a used or made-up code", async () => {
    const h = await harness();
    const authCode = h.services.playGamesCode("g1", "Once");
    const post = () => h.call("POST", "/v1/players", { platform: "android", identity: { kind: "playgames", authCode } });
    expect((await post()).status).toBe(200);
    expect(await post()).toMatchObject({ status: 401, body: { error: "invalid_identity" } });
    expect((await h.call("POST", "/v1/players", { platform: "ios", identity: { kind: "playgames", authCode: "x" } })).status).toBe(400);
  });

  it("says try later when Google is down or the server isn't set up", async () => {
    const h = await harness();
    h.services.googleStatus = 503;
    expect(await h.signInAndroid("g2", "Later")).toMatchObject({ status: 503, body: { error: "identity_unavailable" } });
    h.services.googleStatus = 0;
    const unset = await harness({ GOOGLE_WEB_CLIENT_SECRET: undefined });
    expect((await unset.signInAndroid("g2", "Later")).status).toBe(503);
    const wrong = await harness({ GOOGLE_WEB_CLIENT_SECRET: "wrong" });
    expect((await wrong.signInAndroid("g2", "Later")).status).toBe(503);
  });
});

describe("players from before accounts", () => {
  it("are claimed, scores and all, by the first account that signs in with their playerId", async () => {
    const h = await harness();
    const old = await h.legacy("Dan");
    await DB().prepare("INSERT INTO bests VALUES ('all', ?, 5073, 'ios', 1, ?)").bind(old, h.now).run();
    // Before signing in, the old player can't post.
    expect(await h.submit(h.game(old))).toMatchObject({ status: 403, body: { error: "signin_required" } });
    const r = await h.signInApple("T:_dan", "Daniel", { playerId: old });
    expect(r.body).toEqual({ playerId: old, nickname: "Daniel" });
    expect((await h.call("GET", "/v1/boards/alltime")).body.entries).toEqual([
      { rank: 1, nickname: "Daniel", score: 5073, platform: "ios", verified: true },
    ]);
    expect((await h.submit(h.game(old))).status).toBe(201);
    // Another account can't take it over, and gets its own player.
    const other = await h.signInAndroid("g-other", "Thief", { playerId: old });
    expect(other.body.playerId).not.toBe(old);
    // The same account on another device, still holding the old ID, is the same player.
    expect((await h.signInApple("T:_dan", "Daniel", { playerId: old })).body.playerId).toBe(old);
  });

  it("aren't claimed by an account that already has a player", async () => {
    const h = await harness();
    const mine = (await h.signInApple("T:_mine", "Mine")).body.playerId;
    const old = await h.legacy("Leftover");
    expect((await h.signInApple("T:_mine", "Mine", { playerId: old })).body.playerId).toBe(mine);
    expect((await DB().prepare("SELECT identity FROM players WHERE id = ?").bind(old).first())!.identity).toBeNull();
  });
});

describe("sign-in limits", () => {
  it("limits sign-ins per IP per hour", async () => {
    const h = await harness({ LIMIT_IP_SIGNIN_PER_HOUR: "2" });
    await h.register();
    await h.register();
    expect(await h.signInApple("T:_third", "Third")).toMatchObject({ status: 429, body: { error: "rate_limited" } });
    h.ip = "198.51.100.9";
    expect((await h.signInApple("T:_third", "Third")).status).toBe(200);
  });

  it("never stores raw IPs in KV", async () => {
    const h = await harness();
    await h.register();
    const { keys } = await (env as unknown as AppEnv).KV.list();
    expect(keys.length).toBeGreaterThan(0);
    for (const k of keys) expect(k.name).not.toContain("203.0.113.7");
  });
});

describe("score submission", () => {
  it("accepts a signed-in player's game and returns ranks", async () => {
    const h = await harness();
    const id = await h.register("Apple Ace");
    expect(await h.submit(h.game(id))).toMatchObject({
      status: 201,
      body: { accepted: true, verified: true, week: "2026-11-30", alltime: { rank: 1, best: 1200 }, weekly: { rank: 1, best: 1200 } },
    });
    expect(await DB().prepare("SELECT verified, proof, platform FROM scores").first()).toEqual({
      verified: 1,
      proof: "gamecenter",
      platform: "ios",
    });
  });

  it("takes games from any device the account is on, Mac included", async () => {
    const h = await harness();
    const id = await h.register();
    expect((await h.submit(h.game(id, { platform: "macos" }))).status).toBe(201);
    const droid = (await h.signInAndroid("g9", "Droid")).body.playerId;
    expect((await h.submit(h.game(droid, { platform: "android" }))).status).toBe(201);
    expect(await count("SELECT COUNT(*) AS n FROM scores WHERE proof = 'playgames'")).toBe(1);
  });

  it("ignores the proof older apps still send", async () => {
    const h = await harness();
    const id = await h.register();
    const r = await h.submit({ ...h.game(id), proof: { kind: "appattest", keyId: "AAAA", assertion: "AAAA" } });
    expect(r.status).toBe(201);
  });

  it("rejects implausible games", async () => {
    const h = await harness();
    const id = await h.register();
    const cases: Array<[Record<string, unknown>, RegExp]> = [
      [{ score: 99999, moves: 100 }, /too high/],
      [{ moves: 1000, durationSeconds: 100, score: 5000 }, /too fast/],
      [{ lines: 700, moves: 100 }, /lines/],
      [{ endedAt: Math.floor(T0 / 1000) + 3600 }, /future/],
      [{ endedAt: Math.floor(T0 / 1000) - 8 * 86400 }, /7 days/],
    ];
    for (const [over, why] of cases) {
      const r = await h.submit(h.game(id, over));
      expect(r.status, JSON.stringify(over)).toBe(422);
      expect(r.body.reason).toMatch(why);
    }
    expect((await h.submit(h.game(id, { score: 1.5 }))).status).toBe(400);
    expect((await h.submit(h.game(id, { platform: "windows" }))).status).toBe(400);
  });

  it("ranks progress on both boards, protects ownership and accepts a final game once", async () => {
    const h = await harness();
    const id = await h.register("Apple Ace");
    const other = (await h.signInAndroid("g9", "Droid")).body.playerId;
    const game = h.game(id);
    const save = (changes = {}) => {
      h.now += 6 * SEC;
      return h.call("POST", "/v1/progress", { ...game, savedAt: Math.floor(h.now / SEC), ...changes });
    };
    expect((await save({ score: 999999 })).status).toBe(422);
    expect(await save()).toMatchObject({ status: 201, body: { weekly: { best: 1200 }, alltime: { best: 1200 } } });
    expect((await save({ playerId: other, platform: "android" })).status).toBe(409);
    expect((await save({ savedAt: game.endedAt })).status).toBe(409);
    expect((await save({ moves: 100 })).status).toBe(409);
    expect((await save({ score: 1500, moves: 140 })).body.alltime.best).toBe(1500);
    expect(await count("SELECT COUNT(*) AS n FROM scores WHERE in_progress = 1")).toBe(1);
    h.now += 6 * SEC;
    expect(await h.submit({ ...game, score: 1490, moves: 140 })).toMatchObject({
      status: 201, body: { alltime: { best: 1500 }, weekly: { best: 1500 } },
    });
    expect((await save({ score: 1800, moves: 160 })).status).toBe(409);
    expect(await count("SELECT COUNT(*) AS n FROM scores WHERE in_progress = 0")).toBe(1);
    expect((await save({ ...h.game(other), platform: "android" })).status).toBe(201);
  });

  it("rejects a replayed gameId", async () => {
    const h = await harness();
    const id = await h.register();
    const game = h.game(id);
    expect((await h.submit(game)).status).toBe(201);
    h.now += 60 * SEC;
    expect(await h.submit(game)).toMatchObject({ status: 409, body: { error: "duplicate_game" } });
  });

  it("allows one submission per player per 5 s, and a duplicate doesn't count", async () => {
    const h = await harness();
    const id = await h.register();
    const game = h.game(id);
    expect((await h.submit(game)).status).toBe(201);
    h.now += 2 * SEC;
    expect(await h.submit(h.game(id))).toMatchObject({ status: 429, body: { error: "too_soon", retryAfter: 3 } });
    h.now += 4 * SEC;
    expect((await h.submit(game)).status).toBe(409);
    expect((await h.submit(h.game(id))).status).toBe(201);
  });

  it("limits submissions per IP per hour", async () => {
    const h = await harness({ LIMIT_IP_SCORES_PER_HOUR: "2" });
    const ids = [await h.register(), await h.register(), await h.register()];
    expect((await h.submit(h.game(ids[0]!))).status).toBe(201);
    expect((await h.submit(h.game(ids[1]!))).status).toBe(201);
    expect(await h.submit(h.game(ids[2]!))).toMatchObject({ status: 429, body: { error: "rate_limited" } });
    h.ip = "2001:db8::1";
    expect((await h.submit(h.game(ids[2]!))).status).toBe(201);
  });

  it("returns 404 for an unknown player", async () => {
    const h = await harness();
    const r = await h.submit(h.game("AAAAAAAAAAAAAAAAAAAAAA"));
    expect(r).toMatchObject({ status: 404, body: { error: "unknown_player" } });
  });
});

describe("boards", () => {
  async function submit(h: Harness, id: string, score: number, platform = "macos") {
    h.now += 60 * SEC;
    const r = await h.submit(h.game(id, { platform, score, moves: 300, lines: 50, durationSeconds: 900 }));
    expect(r.status, JSON.stringify(r.body)).toBe(201);
  }

  it("collapses duplicate service aliases before ranking, limiting and locating a player", async () => {
    const h = await harness();
    const a = await h.register("Same");
    const b = await h.register("Same");
    const c = (await h.signInAndroid("another", "Same")).body.playerId;
    await submit(h, a, 3000);
    await submit(h, b, 2500);
    await submit(h, c, 2000, "android");
    for (const board of ["alltime", "weekly"]) {
      const path = "/v1/boards/" + board;
      const list = (await h.call("GET", path + "?limit=2")).body.entries;
      expect(list).toMatchObject([{ rank: 1, score: 3000 }, { rank: 2, score: 2000 }]);
      expect((await h.call("GET", path + "/around/" + b + "?count=0")).body.me)
        .toEqual({ ...list[0], you: true });
    }
    await submit(h, b, 4000);
    expect((await h.call("GET", "/v1/boards/alltime/around/" + a)).body.me.score).toBe(4000);
    await h.admin("POST", "/v1/admin/players/" + b + "/hide");
    expect((await h.call("GET", "/v1/boards/alltime/around/" + a)).body.me.score).toBe(3000);
    expect((await h.call("GET", "/v1/boards/alltime/around/" + b)).body.me).toBeNull();
  });

  it("ranks best scores, ties sharing a rank in the order they got there", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    const b = await h.register("Bob");
    const c = await h.register("Carol");
    const d = await h.register("Dave");
    await submit(h, a, 3000);
    await submit(h, b, 4000);
    await submit(h, c, 3000);
    await submit(h, d, 1000);
    await submit(h, a, 2000); // not a best: ignored
    const r = await h.call("GET", "/v1/boards/alltime");
    expect(r.status).toBe(200);
    expect(r.body).toMatchObject({ board: "alltime", verified: "all" });
    expect(r.body.entries).toEqual([
      { rank: 1, nickname: "Bob", score: 4000, platform: "macos", verified: true },
      { rank: 2, nickname: "Alice", score: 3000, platform: "macos", verified: true },
      { rank: 2, nickname: "Carol", score: 3000, platform: "macos", verified: true },
      { rank: 4, nickname: "Dave", score: 1000, platform: "macos", verified: true },
    ]);
    expect((await h.call("GET", "/v1/boards/alltime?limit=2")).body.entries).toHaveLength(2);
    expect((await h.call("GET", "/v1/boards/alltime?limit=500")).status).toBe(400);
    expect((await h.call("GET", "/v1/boards/monthly")).status).toBe(404);
  });

  it("shows the entries around a player", async () => {
    const h = await harness();
    const ids: string[] = [];
    for (let i = 0; i < 9; i++) {
      ids.push(await h.register(`Player ${i}`));
      await submit(h, ids[i]!, 1000 + i * 100);
    }
    const r = await h.call("GET", `/v1/boards/alltime/around/${ids[4]}?count=2`);
    expect(r.body.me).toEqual({ rank: 5, nickname: "Player 4", score: 1400, platform: "macos", verified: true, you: true });
    expect(r.body.entries.map((e: any) => e.rank)).toEqual([3, 4, 5, 6, 7]);
    const top = await h.call("GET", `/v1/boards/alltime/around/${ids[8]}?count=2`);
    expect(top.body.entries.map((e: any) => e.rank)).toEqual([1, 2, 3]);
    const none = await h.call("GET", `/v1/boards/weekly/around/AAAAAAAAAAAAAAAAAAAAAA`);
    expect(none.body).toMatchObject({ me: null, entries: [] });
  });

  it("never caches a player's own position", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    const first = await h.request("GET", `/v1/boards/alltime/around/${a}?count=0`);
    expect(first.headers.get("cache-control")).toBe("no-store");
    expect((await first.json<any>()).me).toBeNull();
    await submit(h, a, 999);
    const second = await h.call("GET", `/v1/boards/alltime/around/${a}?count=0`);
    expect(second.body.me).toMatchObject({ rank: 1, score: 999 });
  });

  it("starts a new weekly board on Monday 00:00 UTC and keeps the all-time one", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    const b = await h.register("Bob");
    await submit(h, a, 5000);
    h.now = Date.UTC(2026, 11, 6, 23, 58); // Sunday night
    await submit(h, b, 2000);
    let weekly = await h.call("GET", "/v1/boards/weekly");
    expect(weekly.body.week).toBe("2026-11-30");
    expect(weekly.body.entries.map((e: any) => e.nickname)).toEqual(["Alice", "Bob"]);

    h.now = Date.UTC(2026, 11, 7, 0, 1); // Monday
    weekly = await h.call("GET", "/v1/boards/weekly");
    expect(weekly.body).toMatchObject({ week: "2026-12-07", entries: [] });
    await submit(h, b, 1500);
    weekly = await h.call("GET", "/v1/boards/weekly?limit=50"); // a different URL: the last read is cached for 30 s
    expect(weekly.body.entries).toEqual([{ rank: 1, nickname: "Bob", score: 1500, platform: "macos", verified: true }]);
    const last = await h.call("GET", "/v1/boards/weekly?week=2026-11-30");
    expect(last.body.entries.map((e: any) => e.score)).toEqual([5000, 2000]);
    const all = await h.call("GET", "/v1/boards/alltime");
    expect(all.body.entries.map((e: any) => e.score)).toEqual([5000, 2000]);
    expect((await h.call("GET", "/v1/boards/weekly?week=2026-12-14")).status).toBe(400);
  });

  it("files a late game under the week it ended", async () => {
    const h = await harness();
    const a = await h.register();
    h.now = Date.UTC(2026, 11, 7, 1); // Monday 01:00
    const r = await h.submit(h.game(a, { platform: "macos", endedAt: Date.UTC(2026, 11, 6, 22) / 1000 }));
    expect(r.body.week).toBe("2026-11-30");
  });

  it("answers ?verified=only with the same board, every game being from an account", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    await submit(h, a, 2000);
    const only = await h.call("GET", "/v1/boards/alltime?verified=only");
    expect(only.body.entries).toEqual([{ rank: 1, nickname: "Alice", score: 2000, platform: "macos", verified: true }]);
  });

  it("caches public reads for 30 s and allows any origin", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    const first = await h.request("GET", "/v1/boards/alltime");
    expect(first.headers.get("x-cache")).toBe("MISS");
    expect(first.headers.get("access-control-allow-origin")).toBe("*");
    expect(first.headers.get("cache-control")).toBe("public, max-age=30");
    await submit(h, a, 999);
    const second = await h.request("GET", "/v1/boards/alltime");
    expect(second.headers.get("x-cache")).toBe("HIT");
    expect((await second.json<any>()).entries).toEqual([]);
    const pre = await h.request("OPTIONS", "/v1/boards/alltime");
    expect(pre.status).toBe(204);
    expect(pre.headers.get("access-control-allow-methods")).toContain("GET");
    const post = await h.request("POST", "/v1/players", { nickname: "No Cors" });
    expect(post.headers.get("access-control-allow-origin")).toBeNull();
  });
});

describe("admin", () => {
  it("requires the admin token", async () => {
    const h = await harness();
    expect((await h.call("GET", "/v1/admin/players")).status).toBe(401);
    expect((await h.call("GET", "/v1/admin/players", undefined, { authorization: "Bearer wrong" })).status).toBe(401);
    const off = await harness({ ADMIN_TOKEN: undefined });
    expect((await off.admin("GET", "/v1/admin/players")).status).toBe(503);
  });

  it("lists recent players and scores", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    h.now += SEC;
    await h.submit(h.game(a, { platform: "macos" }));
    const players = await h.admin("GET", "/v1/admin/players");
    expect(players.body.players[0]).toMatchObject({ playerId: a, nickname: "Alice", hidden: 0, best: 1200, games: 1, account: "gamecenter" });
    const scores = await h.admin("GET", `/v1/admin/scores?player=${a}`);
    expect(scores.body.scores[0]).toMatchObject({ playerId: a, nickname: "Alice", score: 1200, platform: "macos", verified: 1, proof: "gamecenter" });
    expect((await h.admin("GET", "/v1/admin/players?q=Ali")).body.players).toHaveLength(1);
    expect((await h.admin("GET", "/v1/admin/players?q=Zed")).body.players).toHaveLength(0);
  });

  it("hides and unhides a player everywhere", async () => {
    const h = await harness();
    const a = await h.register("Cheater");
    const b = await h.register("Honest");
    await h.submit(h.game(a, { platform: "macos", score: 4000, moves: 200 }));
    h.now += SEC;
    await h.submit(h.game(b, { platform: "macos", score: 1000 }));
    expect(await h.admin("POST", `/v1/admin/players/${a}/hide`)).toMatchObject({ status: 200, body: { hidden: true } });
    h.now += 60 * SEC;
    const board = await h.call("GET", "/v1/boards/weekly?verified=all&limit=10");
    expect(board.body.entries).toEqual([{ rank: 1, nickname: "Honest", score: 1000, platform: "macos", verified: true }]);
    expect((await h.call("GET", `/v1/boards/alltime/around/${a}`)).body.me).toBeNull();
    await h.admin("POST", `/v1/admin/players/${a}/unhide`);
    const back = await h.call("GET", "/v1/boards/weekly?limit=10");
    expect(back.body.entries.map((e: any) => e.nickname)).toEqual(["Cheater", "Honest"]);
    expect((await h.admin("POST", "/v1/admin/players/AAAAAAAAAAAAAAAAAAAAAA/hide")).status).toBe(404);
  });

  it("force-renames, to a given name or a placeholder, and it sticks through sign-ins", async () => {
    const h = await harness();
    const r0 = await h.signInApple("T:_rude2", "Rude Name");
    const a = r0.body.playerId;
    expect((await h.admin("POST", `/v1/admin/players/${a}/rename`, { nickname: "Polite" })).body.nickname).toBe("Polite");
    expect((await h.signInApple("T:_rude2", "Rude Name")).body).toEqual({ playerId: a, nickname: "Polite" });
    const r = await h.admin("POST", `/v1/admin/players/${a}/rename`);
    expect(r.body.nickname).toMatch(/^Player \d{4}$/);
  });

  it("adds blocklist words, renaming players they catch", async () => {
    const h = await harness();
    const a = await h.register("Grumbleweed");
    const b = await h.register("Nice Person");
    const r = await h.admin("POST", "/v1/admin/blocklist", { word: "grumble" });
    expect(r.status).toBe(201);
    expect(r.body.renamed).toEqual([{ playerId: a, from: "Grumbleweed", to: expect.stringMatching(/^Player \d{4}$/) }]);
    expect((await h.signInApple("T:_grumble", "GRUMBLE.99")).body.nickname).toMatch(/^Player \d{4}$/);
    const list = await h.admin("GET", "/v1/admin/blocklist");
    expect(list.body.words).toMatchObject([{ word: "grumble", mode: "contains" }]);
    expect(list.body.builtin).toBeGreaterThan(100);
    expect((await h.admin("DELETE", "/v1/admin/blocklist/grumble")).body.removed).toBe(true);
    expect((await h.signInApple("T:_grumble", "GRUMBLE.99")).body.nickname).toBe("GRUMBLE.99");
    expect((await DB().prepare("SELECT nickname FROM players WHERE id = ?").bind(b).first())!.nickname).toBe("Nice Person");
  });

  it("removes a word containing % and answers 400 to a malformed path", async () => {
    const h = await harness();
    await h.admin("POST", "/v1/admin/blocklist", { word: "100%" });
    expect((await h.admin("DELETE", "/v1/admin/blocklist/100%25")).body).toMatchObject({ word: "100%", removed: true });
    expect((await h.admin("DELETE", "/v1/admin/blocklist/%E0%A4%A")).status).toBe(400);
  });

  it("deletes a player", async () => {
    const h = await harness();
    const a = await h.register();
    expect((await h.admin("DELETE", `/v1/admin/players/${a}`)).body.deleted).toBe(true);
    expect(await count("SELECT COUNT(*) AS n FROM players")).toBe(0);
  });
});

describe("housekeeping", () => {
  it("prunes old weekly boards, old games and idle players", async () => {
    const h = await harness();
    const active = await h.register("Active");
    const idle = await h.register("Idle");
    await h.submit(h.game(active, { platform: "macos" }));
    await DB().prepare("INSERT INTO bests VALUES ('w:2026-06-01', ?, 100, 'ios', 1, 0)").bind(active).run();

    await housekeeping(h.env, T0 + 10 * 86400_000);
    expect(await count("SELECT COUNT(*) AS n FROM bests WHERE board = 'w:2026-06-01'")).toBe(0);
    expect(await count("SELECT COUNT(*) AS n FROM players")).toBe(2);

    await housekeeping(h.env, T0 + 120 * 86400_000);
    expect(await count("SELECT COUNT(*) AS n FROM scores")).toBe(0); // older than 90 days
    expect(await count("SELECT COUNT(*) AS n FROM bests WHERE board = 'all'")).toBe(1); // all-time stays
    expect(await count("SELECT COUNT(*) AS n FROM players WHERE id = ?", idle)).toBe(0);
    expect(await count("SELECT COUNT(*) AS n FROM players WHERE id = ?", active)).toBe(1);
  });
});
