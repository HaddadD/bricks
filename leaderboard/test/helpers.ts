// Drives the app in-process with a controllable clock, test CA and fake Google.

import { createExecutionContext, env, waitOnExecutionContext } from "cloudflare:test";
import { createApp } from "../src/app";
import { sha256, toBase64Url } from "../src/bytes";
import { signedBytes } from "../src/canonical";
import type { AppEnv } from "../src/env";
import { resetGoogleTokenCache } from "../src/playintegrity";
import { type FakeCA, FakeDevice, makeCA } from "./fake-appattest";
import { type FakeGoogle, goodVerdict, makeGoogle } from "./fake-google";

export const APP_ID = "76C669ZZ43.ca.wilsonlam.bricks";
export const ADMIN = "test-admin-token";
/** Wednesday 2026-12-02 12:00 UTC. */
export const T0 = Date.UTC(2026, 11, 2, 12, 0, 0);

let ca: FakeCA | null = null;
let origin = 0;

export async function resetStorage(): Promise<void> {
  const db = (env as unknown as AppEnv).DB;
  await db.batch(
    ["bests", "scores", "attest_keys", "players", "blocklist"].map((t) => db.prepare(`DELETE FROM ${t}`)),
  );
  const kv = (env as unknown as AppEnv).KV;
  const { keys } = await kv.list();
  await Promise.all(keys.map((k) => kv.delete(k.name)));
  resetGoogleTokenCache();
}

export interface Harness {
  now: number;
  ca: FakeCA;
  google: FakeGoogle;
  env: AppEnv;
  ip: string;
  request(method: string, path: string, body?: unknown, headers?: Record<string, string>): Promise<Response>;
  call<T = any>(method: string, path: string, body?: unknown, headers?: Record<string, string>): Promise<{ status: number; body: T }>;
  admin<T = any>(method: string, path: string, body?: unknown): Promise<{ status: number; body: T }>;
  register(nickname?: string): Promise<string>;
  appleDevice(playerId: string): Promise<FakeDevice>;
  game(playerId: string, over?: Record<string, unknown>): Record<string, unknown>;
  submitApple(device: FakeDevice, game: Record<string, unknown>): Promise<{ status: number; body: any }>;
  submitAndroid(game: Record<string, unknown>, verdict?: (hash: string) => any): Promise<{ status: number; body: any }>;
}

let gameCounter = 0;

export async function harness(envOver: Partial<AppEnv> = {}): Promise<Harness> {
  ca ??= await makeCA("Test App Attestation", T0);
  const google = await makeGoogle();
  const base = `https://t${++origin}.test`;
  const h: Harness = {
    now: T0,
    ca,
    google,
    ip: "203.0.113.7",
    env: {
      ...(env as unknown as AppEnv),
      ADMIN_TOKEN: ADMIN,
      GOOGLE_SA_JSON: google.saJson,
      REQUIRE_ATTESTATION: "",
      ALLOW_DEV_ATTESTATION: "",
      ...envOver,
    },
    async request(method, path, body, headers = {}) {
      const app = createApp({ now: () => h.now, appleRootsPem: [ca!.rootPem], fetch: google.fetch });
      const req = new Request(`${base}${path}`, {
        method,
        headers: {
          "cf-connecting-ip": h.ip,
          ...(body !== undefined ? { "content-type": "application/json" } : {}),
          ...headers,
        },
        body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body),
      });
      const ctx = createExecutionContext();
      const res = await app.fetch(req, h.env, ctx);
      await waitOnExecutionContext(ctx);
      return res;
    },
    async call(method, path, body, headers) {
      const res = await h.request(method, path, body, headers);
      return { status: res.status, body: await res.json() };
    },
    admin(method, path, body) {
      return h.call(method, path, body, { authorization: `Bearer ${ADMIN}` });
    },
    async register(nickname = `Tester ${++gameCounter}`) {
      const r = await h.call("POST", "/v1/players", { nickname });
      if (r.status !== 201) throw new Error(`register failed: ${JSON.stringify(r.body)}`);
      return r.body.playerId as string;
    },
    async appleDevice(playerId) {
      const device = await FakeDevice.create(APP_ID);
      const { body: ch } = await h.call("POST", "/v1/attest/challenge");
      const attestationObject = await device.attest(ca!, { appId: APP_ID, challenge: ch.challenge, now: h.now });
      const r = await h.call("POST", "/v1/attest/apple", {
        playerId,
        keyId: device.keyId,
        challenge: ch.challenge,
        attestationObject,
      });
      if (r.status !== 201) throw new Error(`attest failed: ${JSON.stringify(r.body)}`);
      return device;
    },
    game(playerId, over = {}) {
      return {
        playerId,
        platform: "ios",
        appVersion: "1.8 (1)",
        score: 1200,
        lines: 40,
        moves: 120,
        durationSeconds: 600,
        gameId: `00000000-0000-4000-8000-${String(++gameCounter).padStart(12, "0")}`,
        endedAt: Math.floor(h.now / 1000) - 30,
        ...over,
      };
    },
    async submitApple(device, game) {
      const assertion = await device.assert(signedBytes(game));
      return h.call("POST", "/v1/scores", { ...game, proof: { kind: "appattest", keyId: device.keyId, assertion } });
    },
    async submitAndroid(game, verdict) {
      const g = { ...game, platform: "android" };
      const hash = toBase64Url(await sha256(signedBytes(g)));
      const token = `integrity-${++gameCounter}`;
      google.verdicts.set(token, verdict ? verdict(hash) : goodVerdict(hash, h.now));
      return h.call("POST", "/v1/scores", { ...g, proof: { kind: "playintegrity", token } });
    },
  };
  return h;
}
