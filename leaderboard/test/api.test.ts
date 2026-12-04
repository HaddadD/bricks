import { env } from "cloudflare:test";
import { beforeEach, describe, expect, it } from "vitest";
import { housekeeping } from "../src/app";
import type { AppEnv } from "../src/env";
import { FakeDevice } from "./fake-appattest";
import { goodVerdict } from "./fake-google";
import { APP_ID, type Harness, harness, resetStorage, T0 } from "./helpers";

const DB = () => (env as unknown as AppEnv).DB;
const count = async (sql: string, ...args: unknown[]) =>
  (await DB().prepare(sql).bind(...args).first<{ n: number }>())!.n;
const SEC = 1000;

beforeEach(resetStorage);

describe("players", () => {
  it("registers with a cleaned nickname and a random playerId", async () => {
    const h = await harness();
    const r = await h.call("POST", "/v1/players", { nickname: "  Brick   Layer " });
    expect(r.status).toBe(201);
    expect(r.body.nickname).toBe("Brick Layer");
    expect(r.body.playerId).toMatch(/^[A-Za-z0-9_-]{22}$/);
    const r2 = await h.call("POST", "/v1/players", { nickname: "Brick Layer" });
    expect(r2.body.playerId).not.toBe(r.body.playerId);
  });

  it("refuses bad nicknames with a reason", async () => {
    const h = await harness();
    expect(await h.call("POST", "/v1/players", { nickname: "f.u.c.k" })).toMatchObject({
      status: 422,
      body: { error: "invalid_nickname", reason: "blocked" },
    });
    expect((await h.call("POST", "/v1/players", { nickname: "ab" })).body.reason).toBe("length");
    expect((await h.call("POST", "/v1/players", { nickname: "<script>" })).body.reason).toBe("characters");
    expect((await h.call("POST", "/v1/players", "not json")).status).toBe(400);
  });

  it("limits registrations per IP per hour", async () => {
    const h = await harness({ LIMIT_IP_REGISTER_PER_HOUR: "2" });
    await h.register();
    await h.register();
    const r = await h.call("POST", "/v1/players", { nickname: "Third One" });
    expect(r.status).toBe(429);
    expect(r.body.error).toBe("rate_limited");
    h.ip = "198.51.100.9";
    expect((await h.call("POST", "/v1/players", { nickname: "Other Net" })).status).toBe(201);
    h.ip = "203.0.113.7";
    h.now += 3600 * SEC;
    expect((await h.call("POST", "/v1/players", { nickname: "Next Hour" })).status).toBe(201);
  });

  it("never stores raw IPs in KV", async () => {
    const h = await harness();
    await h.register();
    const { keys } = await (env as unknown as AppEnv).KV.list();
    expect(keys.length).toBeGreaterThan(0);
    for (const k of keys) expect(k.name).not.toContain("203.0.113.7");
  });
});

describe("App Attest registration", () => {
  it("registers a device key against a one-time challenge", async () => {
    const h = await harness();
    const id = await h.register();
    const device = await FakeDevice.create(APP_ID);
    const { body: ch } = await h.call("POST", "/v1/attest/challenge");
    expect(ch.expiresInSeconds).toBe(300);
    const attestationObject = await device.attest(h.ca, { appId: APP_ID, challenge: ch.challenge, now: h.now });
    const body = { playerId: id, keyId: device.keyId, challenge: ch.challenge, attestationObject };
    expect(await h.call("POST", "/v1/attest/apple", body)).toMatchObject({
      status: 201,
      body: { keyId: device.keyId, environment: "production" },
    });
    expect(await count("SELECT COUNT(*) AS n FROM attest_keys WHERE player_id = ?", id)).toBe(1);
    // The challenge is spent.
    expect((await h.call("POST", "/v1/attest/apple", body)).body.error).toBe("invalid_challenge");
  });

  it("refuses unknown challenges and foreign chains", async () => {
    const h = await harness();
    const id = await h.register();
    const device = await FakeDevice.create(APP_ID);
    const attestationObject = await device.attest(h.ca, { appId: APP_ID, challenge: "made-up-challenge-123", now: h.now });
    expect(
      (await h.call("POST", "/v1/attest/apple", { playerId: id, keyId: device.keyId, challenge: "made-up-challenge-123", attestationObject })).body.error,
    ).toBe("invalid_challenge");

    const { body: ch } = await h.call("POST", "/v1/attest/challenge");
    const wrongChallenge = await device.attest(h.ca, { appId: APP_ID, challenge: "something-else-entirely", now: h.now });
    const r = await h.call("POST", "/v1/attest/apple", { playerId: id, keyId: device.keyId, challenge: ch.challenge, attestationObject: wrongChallenge });
    expect(r).toMatchObject({ status: 401, body: { error: "invalid_attestation" } });
  });

  it("lets one player register several devices, but a key only once", async () => {
    const h = await harness();
    const id = await h.register();
    await h.appleDevice(id);
    const d2 = await h.appleDevice(id);
    expect(await count("SELECT COUNT(*) AS n FROM attest_keys WHERE player_id = ?", id)).toBe(2);
    const { body: ch } = await h.call("POST", "/v1/attest/challenge");
    const again = await d2.attest(h.ca, { appId: APP_ID, challenge: ch.challenge, now: h.now });
    const r = await h.call("POST", "/v1/attest/apple", { playerId: id, keyId: d2.keyId, challenge: ch.challenge, attestationObject: again });
    expect(r.status).toBe(409);
  });

  it("makes room for a new key by dropping the one used longest ago", async () => {
    const h = await harness({ LIMIT_IP_ATTEST_PER_HOUR: "100" });
    const id = await h.register();
    const first = await h.appleDevice(id);
    for (let i = 1; i < 20; i++) {
      h.now += SEC;
      await h.appleDevice(id);
    }
    h.now += SEC;
    const latest = await h.appleDevice(id);
    expect(await count("SELECT COUNT(*) AS n FROM attest_keys WHERE player_id = ?", id)).toBe(20);
    expect(await count("SELECT COUNT(*) AS n FROM attest_keys WHERE key_id = ?", first.keyId)).toBe(0);
    expect((await h.submitApple(latest, h.game(id))).status).toBe(201);
  });
});

describe("score submission", () => {
  it("accepts an attested Apple game as verified and returns ranks", async () => {
    const h = await harness();
    const id = await h.register("Apple Ace");
    const device = await h.appleDevice(id);
    const r = await h.submitApple(device, h.game(id));
    expect(r).toMatchObject({
      status: 201,
      body: { accepted: true, verified: true, week: "2026-11-30", alltime: { rank: 1, best: 1200 }, weekly: { rank: 1, best: 1200 } },
    });
    const row = await DB().prepare("SELECT verified, proof, platform FROM scores").first();
    expect(row).toEqual({ verified: 1, proof: "appattest", platform: "ios" });
  });

  it("rejects a replayed assertion and a stale counter", async () => {
    const h = await harness();
    const id = await h.register();
    const device = await h.appleDevice(id);
    const game = h.game(id);
    const { signedBytes } = await import("../src/canonical");
    const assertion = await device.assert(signedBytes(game));
    const proof = { kind: "appattest", keyId: device.keyId, assertion };
    expect((await h.call("POST", "/v1/scores", { ...game, proof })).status).toBe(201);
    h.now += 10 * SEC;
    const replay = await h.call("POST", "/v1/scores", { ...game, proof });
    expect(replay).toMatchObject({ status: 401, body: { error: "invalid_proof" } });
    // A fresh signature with an old counter fails too.
    h.now += 10 * SEC;
    const game2 = h.game(id);
    const old = await device.assert(signedBytes(game2), { counter: 1 });
    const r = await h.call("POST", "/v1/scores", { ...game2, proof: { kind: "appattest", keyId: device.keyId, assertion: old } });
    expect(r.body.message).toMatch(/counter/);
  });

  it("rejects an assertion over a different body", async () => {
    const h = await harness();
    const id = await h.register();
    const device = await h.appleDevice(id);
    const game = h.game(id);
    const { signedBytes } = await import("../src/canonical");
    const assertion = await device.assert(signedBytes(game));
    const r = await h.call("POST", "/v1/scores", { ...game, score: 4000, proof: { kind: "appattest", keyId: device.keyId, assertion } });
    expect(r).toMatchObject({ status: 401, body: { error: "invalid_proof" } });
    expect(await count("SELECT COUNT(*) AS n FROM scores")).toBe(0);
  });

  it("refuses another player's key and unknown keys", async () => {
    const h = await harness();
    const a = await h.register();
    const b = await h.register();
    const deviceA = await h.appleDevice(a);
    expect((await h.submitApple(deviceA, h.game(b))).body.message).toMatch(/another player/);
    const stranger = await FakeDevice.create(APP_ID);
    expect((await h.submitApple(stranger, h.game(a))).body.error).toBe("unknown_key");
  });

  it("accepts an unverified Mac game with stricter limits", async () => {
    const h = await harness();
    const id = await h.register("Mac Player");
    const r = await h.call("POST", "/v1/scores", h.game(id, { platform: "macos" }));
    expect(r).toMatchObject({ status: 201, body: { verified: false } });
    expect(await DB().prepare("SELECT proof, verified FROM scores").first()).toEqual({ proof: "none", verified: 0 });

    // 30 points a move passes verified limits (36) but not unverified ones (24).
    h.now += 60 * SEC;
    const fast = h.game(id, { platform: "macos", score: 3000, moves: 100, durationSeconds: 300 });
    expect(await h.call("POST", "/v1/scores", fast)).toMatchObject({ status: 422, body: { error: "implausible" } });
    const device = await h.appleDevice(id);
    h.now += 60 * SEC;
    expect((await h.submitApple(device, { ...fast, platform: "ios" })).status).toBe(201);
  });

  it("enforces REQUIRE_ATTESTATION per platform", async () => {
    const h = await harness({ REQUIRE_ATTESTATION: "ios, android" });
    const id = await h.register();
    expect(await h.call("POST", "/v1/scores", h.game(id, { platform: "ios" }))).toMatchObject({
      status: 403,
      body: { error: "attestation_required" },
    });
    h.now += 60 * SEC;
    expect((await h.call("POST", "/v1/scores", h.game(id, { platform: "macos" }))).status).toBe(201);
  });

  it("REQUIRE_ATTESTATION=all refuses every unverified score and rename", async () => {
    const h = await harness({ REQUIRE_ATTESTATION: "all" });
    const id = await h.register();
    for (const platform of ["ios", "macos", "tvos", "android"]) {
      expect(await h.call("POST", "/v1/scores", h.game(id, { platform }))).toMatchObject({
        status: 403,
        body: { error: "attestation_required" },
      });
      h.now += 60 * SEC;
    }
    const weak = (hash: string) => goodVerdict(hash, h.now, { deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_BASIC_INTEGRITY"] } });
    expect(await h.submitAndroid(h.game(id), weak)).toMatchObject({ status: 403, body: { reason: "device_integrity" } });
    h.now += 60 * SEC;
    expect(await h.submitAndroid(h.game(id), (hash) => goodVerdict(hash, h.now))).toMatchObject({
      status: 201,
      body: { verified: true },
    });
  });

  it("accepts a Play Integrity game, recording but not requiring PLAY_RECOGNIZED", async () => {
    const h = await harness();
    const id = await h.register("Droid");
    const r = await h.submitAndroid(h.game(id), (hash) =>
      goodVerdict(hash, h.now, { appIntegrity: { appRecognitionVerdict: "UNRECOGNIZED_VERSION" } }),
    );
    expect(r).toMatchObject({ status: 201, body: { verified: true } });
    const row = await DB().prepare("SELECT proof, verdict FROM scores").first<{ proof: string; verdict: string }>();
    expect(row!.proof).toBe("playintegrity");
    expect(JSON.parse(row!.verdict)).toMatchObject({ app: "UNRECOGNIZED_VERSION", deviceOk: true });
  });

  it("treats a device without MEETS_DEVICE_INTEGRITY as unverified", async () => {
    const h = await harness();
    const id = await h.register();
    const weak = (hash: string) => goodVerdict(hash, h.now, { deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_BASIC_INTEGRITY"] } });
    expect(await h.submitAndroid(h.game(id), weak)).toMatchObject({
      status: 201,
      body: { verified: false, reason: "device_integrity" },
    });
    const strict = await harness({ REQUIRE_ATTESTATION: "android" });
    strict.now = h.now + 60 * SEC;
    expect(await strict.submitAndroid(strict.game(id), weak)).toMatchObject({
      status: 403,
      body: { reason: "device_integrity" },
    });
  });

  it("rejects an integrity token for another body", async () => {
    const h = await harness();
    const id = await h.register();
    const r = await h.submitAndroid(h.game(id), () => goodVerdict("hash-of-something-else", h.now));
    expect(r).toMatchObject({ status: 401, body: { error: "invalid_proof" } });
  });

  it("falls back to unverified when Google isn't set up", async () => {
    const h = await harness({ GOOGLE_SA_JSON: undefined });
    const id = await h.register();
    expect(await h.submitAndroid(h.game(id))).toMatchObject({
      status: 201,
      body: { verified: false, reason: "integrity_unavailable" },
    });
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
      const r = await h.call("POST", "/v1/scores", h.game(id, over));
      expect(r.status, JSON.stringify(over)).toBe(422);
      expect(r.body.reason).toMatch(why);
    }
    expect((await h.call("POST", "/v1/scores", h.game(id, { score: 1.5 }))).status).toBe(400);
    expect((await h.call("POST", "/v1/scores", h.game(id, { platform: "windows" }))).status).toBe(400);
  });

  it("rejects a replayed gameId", async () => {
    const h = await harness();
    const id = await h.register();
    const game = h.game(id, { platform: "macos" });
    expect((await h.call("POST", "/v1/scores", game)).status).toBe(201);
    h.now += 60 * SEC;
    expect(await h.call("POST", "/v1/scores", game)).toMatchObject({ status: 409, body: { error: "duplicate_game" } });
  });

  it("allows one submission per player per 5 s (30 s unverified)", async () => {
    const h = await harness();
    const id = await h.register();
    const device = await h.appleDevice(id);
    expect((await h.submitApple(device, h.game(id))).status).toBe(201);
    h.now += 2 * SEC;
    const r = await h.submitApple(device, h.game(id));
    expect(r).toMatchObject({ status: 429, body: { error: "too_soon" } });
    h.now += 4 * SEC;
    expect((await h.submitApple(device, h.game(id))).status).toBe(201);

    h.now += 10 * SEC;
    expect((await h.call("POST", "/v1/scores", h.game(id, { platform: "macos" }))).status).toBe(429);
    h.now += 30 * SEC;
    expect((await h.call("POST", "/v1/scores", h.game(id, { platform: "macos" }))).status).toBe(201);
  });

  it("doesn't hold a rejected or duplicate game against the next one", async () => {
    const h = await harness();
    const id = await h.register();
    const device = await h.appleDevice(id);
    const game = h.game(id);
    const { signedBytes } = await import("../src/canonical");
    const assertion = await device.assert(signedBytes(game));
    const forged = { ...game, score: 4000, proof: { kind: "appattest", keyId: device.keyId, assertion } };
    expect((await h.call("POST", "/v1/scores", forged)).status).toBe(401);
    expect((await h.submitApple(device, game)).status).toBe(201);
    h.now += 6 * SEC;
    expect((await h.submitApple(device, game)).status).toBe(409);
    expect((await h.submitApple(device, h.game(id))).status).toBe(201);
    h.now += SEC;
    const soon = await h.submitApple(device, h.game(id));
    expect(soon).toMatchObject({ status: 429, body: { error: "too_soon", retryAfter: 4 } });
  });

  it("limits submissions per IP per hour", async () => {
    const h = await harness({ LIMIT_IP_SCORES_PER_HOUR: "2" });
    const ids = [await h.register(), await h.register(), await h.register()];
    expect((await h.call("POST", "/v1/scores", h.game(ids[0]!, { platform: "macos" }))).status).toBe(201);
    expect((await h.call("POST", "/v1/scores", h.game(ids[1]!, { platform: "macos" }))).status).toBe(201);
    const r = await h.call("POST", "/v1/scores", h.game(ids[2]!, { platform: "macos" }));
    expect(r.status).toBe(429);
    expect(r.body.error).toBe("rate_limited");
    h.ip = "2001:db8::1";
    expect((await h.call("POST", "/v1/scores", h.game(ids[2]!, { platform: "macos" }))).status).toBe(201);
  });

  it("returns 404 for an unknown player", async () => {
    const h = await harness();
    const r = await h.call("POST", "/v1/scores", h.game("AAAAAAAAAAAAAAAAAAAAAA", { platform: "macos" }));
    expect(r).toMatchObject({ status: 404, body: { error: "unknown_player" } });
  });
});

describe("boards", () => {
  async function submit(h: Harness, id: string, score: number, platform = "macos") {
    h.now += 60 * SEC;
    const r = await h.call("POST", "/v1/scores", h.game(id, { platform, score, moves: 300, lines: 50, durationSeconds: 900 }));
    expect(r.status, JSON.stringify(r.body)).toBe(201);
  }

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
      { rank: 1, nickname: "Bob", score: 4000, platform: "macos", verified: false },
      { rank: 2, nickname: "Alice", score: 3000, platform: "macos", verified: false },
      { rank: 2, nickname: "Carol", score: 3000, platform: "macos", verified: false },
      { rank: 4, nickname: "Dave", score: 1000, platform: "macos", verified: false },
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
    expect(r.body.me).toEqual({ rank: 5, nickname: "Player 4", score: 1400, platform: "macos", verified: false, you: true });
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
    expect(weekly.body.entries).toEqual([{ rank: 1, nickname: "Bob", score: 1500, platform: "macos", verified: false }]);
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
    const r = await h.call("POST", "/v1/scores", h.game(a, { platform: "macos", endedAt: Date.UTC(2026, 11, 6, 22) / 1000 }));
    expect(r.body.week).toBe("2026-11-30");
  });

  it("keeps a verified-only board with each player's best verified game", async () => {
    const h = await harness();
    const a = await h.register("Alice");
    const device = await h.appleDevice(a);
    h.now += 60 * SEC;
    expect((await h.submitApple(device, h.game(a, { score: 2000 }))).status).toBe(201);
    await submit(h, a, 3000, "macos"); // unverified, higher
    const b = await h.register("Bob");
    await submit(h, b, 2500, "macos");
    const all = await h.call("GET", "/v1/boards/alltime?verified=all");
    expect(all.body.entries.map((e: any) => [e.nickname, e.score, e.verified])).toEqual([
      ["Alice", 3000, false],
      ["Bob", 2500, false],
    ]);
    const only = await h.call("GET", "/v1/boards/alltime?verified=only");
    expect(only.body.entries).toEqual([{ rank: 1, nickname: "Alice", score: 2000, platform: "ios", verified: true }]);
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

describe("renaming and deleting", () => {
  async function signed(h: Harness, device: FakeDevice, body: Record<string, unknown>) {
    const { signedBytes } = await import("../src/canonical");
    return { ...body, proof: { kind: "appattest", keyId: device.keyId, assertion: await device.assert(signedBytes(body)) } };
  }

  it("renames with an assertion, and unverified only where allowed", async () => {
    const h = await harness({ REQUIRE_ATTESTATION: "ios" });
    const id = await h.register("Old Name");
    const device = await h.appleDevice(id);
    const ts = Math.floor(h.now / 1000);
    const body = await signed(h, device, { action: "rename", playerId: id, platform: "ios", nickname: "New Name", ts });
    expect(await h.call("PATCH", `/v1/players/${id}`, body)).toMatchObject({
      status: 200,
      body: { nickname: "New Name", verified: true },
    });
    const unverified = { action: "rename", playerId: id, platform: "ios", nickname: "Sneaky", ts };
    expect((await h.call("PATCH", `/v1/players/${id}`, unverified)).status).toBe(403);
    expect((await h.call("PATCH", `/v1/players/${id}`, { ...unverified, platform: "macos" })).status).toBe(200);
    const blocked = await signed(h, device, { action: "rename", playerId: id, platform: "ios", nickname: "Sh1t Head", ts });
    expect((await h.call("PATCH", `/v1/players/${id}`, blocked)).body.reason).toBe("blocked");
    const stale = { ...unverified, platform: "macos", ts: ts - 600 };
    expect((await h.call("PATCH", `/v1/players/${id}`, stale)).status).toBe(400);
    expect((await h.call("PATCH", `/v1/players/${id}`, { ...unverified, platform: "macos", action: "delete" })).status).toBe(400);
  });

  it("deletes everything stored for a player", async () => {
    const h = await harness({ REQUIRE_ATTESTATION: "ios,ipados,macos,tvos,visionos,watchos,android" });
    const id = await h.register("Leaving Soon");
    const keep = await h.register("Staying");
    const device = await h.appleDevice(id);
    const other = await h.appleDevice(keep);
    expect((await h.submitApple(device, h.game(id))).status).toBe(201);
    expect((await h.submitApple(other, h.game(keep))).status).toBe(201);
    const ts = Math.floor(h.now / 1000);
    // Deleting never needs attestation, even where scores do...
    const wrongId = { action: "delete", playerId: keep, platform: "macos", ts };
    expect((await h.call("DELETE", `/v1/players/${id}`, wrongId)).status).toBe(400);
    // ...but a proof that is sent must be valid.
    const badProof = { action: "delete", playerId: id, platform: "ios", ts, proof: { kind: "appattest", keyId: device.keyId, assertion: "AAAA" } };
    expect((await h.call("DELETE", `/v1/players/${id}`, badProof)).status).toBe(401);
    const r = await h.call("DELETE", `/v1/players/${id}`, { action: "delete", playerId: id, platform: "macos", ts });
    expect(r).toMatchObject({ status: 200, body: { deleted: true } });
    for (const [table, col] of [["players", "id"], ["attest_keys", "player_id"], ["scores", "player_id"], ["bests", "player_id"]]) {
      expect(await count(`SELECT COUNT(*) AS n FROM ${table} WHERE ${col} = ?`, id), table).toBe(0);
    }
    expect(await count("SELECT COUNT(*) AS n FROM bests WHERE player_id = ?", keep)).toBeGreaterThan(0);
    expect((await h.call("DELETE", `/v1/players/${id}`, { action: "delete", playerId: id, platform: "macos", ts })).status).toBe(404);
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
    await h.call("POST", "/v1/scores", h.game(a, { platform: "macos" }));
    const players = await h.admin("GET", "/v1/admin/players");
    expect(players.body.players[0]).toMatchObject({ playerId: a, nickname: "Alice", hidden: 0, best: 1200, games: 1, keys: 0 });
    const scores = await h.admin("GET", `/v1/admin/scores?player=${a}`);
    expect(scores.body.scores[0]).toMatchObject({ playerId: a, nickname: "Alice", score: 1200, platform: "macos", verified: 0 });
    expect((await h.admin("GET", "/v1/admin/players?q=Ali")).body.players).toHaveLength(1);
    expect((await h.admin("GET", "/v1/admin/players?q=Zed")).body.players).toHaveLength(0);
  });

  it("hides and unhides a player everywhere", async () => {
    const h = await harness();
    const a = await h.register("Cheater");
    const b = await h.register("Honest");
    await h.call("POST", "/v1/scores", h.game(a, { platform: "macos", score: 4000, moves: 200 }));
    h.now += SEC;
    await h.call("POST", "/v1/scores", h.game(b, { platform: "macos", score: 1000 }));
    expect(await h.admin("POST", `/v1/admin/players/${a}/hide`)).toMatchObject({ status: 200, body: { hidden: true } });
    h.now += 60 * SEC;
    const board = await h.call("GET", "/v1/boards/weekly?verified=all&limit=10");
    expect(board.body.entries).toEqual([{ rank: 1, nickname: "Honest", score: 1000, platform: "macos", verified: false }]);
    expect((await h.call("GET", `/v1/boards/alltime/around/${a}`)).body.me).toBeNull();
    await h.admin("POST", `/v1/admin/players/${a}/unhide`);
    const back = await h.call("GET", "/v1/boards/weekly?limit=10");
    expect(back.body.entries.map((e: any) => e.nickname)).toEqual(["Cheater", "Honest"]);
    expect((await h.admin("POST", "/v1/admin/players/AAAAAAAAAAAAAAAAAAAAAA/hide")).status).toBe(404);
  });

  it("force-renames, to a given name or a placeholder", async () => {
    const h = await harness();
    const a = await h.register("Rude Name");
    expect((await h.admin("POST", `/v1/admin/players/${a}/rename`, { nickname: "Polite" })).body.nickname).toBe("Polite");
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
    expect((await h.call("POST", "/v1/players", { nickname: "GRUMBLE.99" })).body.reason).toBe("blocked");
    const list = await h.admin("GET", "/v1/admin/blocklist");
    expect(list.body.words).toMatchObject([{ word: "grumble", mode: "contains" }]);
    expect(list.body.builtin).toBeGreaterThan(100);
    expect((await h.admin("DELETE", "/v1/admin/blocklist/grumble")).body.removed).toBe(true);
    expect((await h.call("POST", "/v1/players", { nickname: "GRUMBLE.99" })).status).toBe(201);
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
    await h.call("POST", "/v1/scores", h.game(active, { platform: "macos" }));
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
