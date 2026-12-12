// Drives the app in-process with a controllable clock and fake Apple and Google.

import { createExecutionContext, env, waitOnExecutionContext } from "cloudflare:test";
import { createApp } from "../src/app";
import type { AppEnv } from "../src/env";
import { resetAppleKeyCache } from "../src/identity";
import { type FakeServices, makeServices, WEB_CLIENT_ID, WEB_CLIENT_SECRET } from "./fake-google";

export const ADMIN = "test-admin-token";
/** Wednesday 2026-12-02 12:00 UTC. */
export const T0 = Date.UTC(2026, 11, 2, 12, 0, 0);

let services: FakeServices | null = null;
let origin = 0;

export async function resetStorage(): Promise<void> {
  const db = (env as unknown as AppEnv).DB;
  await db.batch(["bests", "scores", "players", "blocklist"].map((t) => db.prepare(`DELETE FROM ${t}`)));
  const kv = (env as unknown as AppEnv).KV;
  const { keys } = await kv.list();
  await Promise.all(keys.map((k) => kv.delete(k.name)));
  resetAppleKeyCache();
}

export interface Harness {
  now: number;
  services: FakeServices;
  env: AppEnv;
  ip: string;
  request(method: string, path: string, body?: unknown, headers?: Record<string, string>): Promise<Response>;
  call<T = any>(method: string, path: string, body?: unknown, headers?: Record<string, string>): Promise<{ status: number; body: T }>;
  admin<T = any>(method: string, path: string, body?: unknown): Promise<{ status: number; body: T }>;
  /** Signs in a new Game Center player with this alias and returns their playerId. */
  register(alias?: string): Promise<string>;
  /** POST /v1/players as a Game Center player. */
  signInApple(teamPlayerId: string, alias?: string, extra?: Record<string, unknown>): Promise<{ status: number; body: any }>;
  /** POST /v1/players as a Play Games player. */
  signInAndroid(pgPlayerId: string, displayName: string, extra?: Record<string, unknown>): Promise<{ status: number; body: any }>;
  /** A player from before accounts (no identity), as the old app made them. */
  legacy(nickname: string): Promise<string>;
  game(playerId: string, over?: Record<string, unknown>): Record<string, unknown>;
  submit(game: Record<string, unknown>): Promise<{ status: number; body: any }>;
}

let counter = 0;

export async function harness(envOver: Partial<AppEnv> = {}): Promise<Harness> {
  services ??= await makeServices(T0);
  services.googleStatus = 0;
  const base = `https://t${++origin}.test`;
  const h: Harness = {
    now: T0,
    services,
    ip: "203.0.113.7",
    env: {
      ...(env as unknown as AppEnv),
      ADMIN_TOKEN: ADMIN,
      GOOGLE_WEB_CLIENT_ID: WEB_CLIENT_ID,
      GOOGLE_WEB_CLIENT_SECRET: WEB_CLIENT_SECRET,
      ...envOver,
    },
    async request(method, path, body, headers = {}) {
      const app = createApp({ now: () => h.now, fetch: services!.fetch });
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
    async signInApple(teamPlayerId, alias, extra = {}) {
      const identity = await services!.gameCenter(teamPlayerId, { now: h.now });
      return h.call("POST", "/v1/players", { platform: "ios", identity, nickname: alias, ...extra });
    },
    async signInAndroid(pgPlayerId, displayName, extra = {}) {
      const authCode = services!.playGamesCode(pgPlayerId, displayName);
      return h.call("POST", "/v1/players", { platform: "android", identity: { kind: "playgames", authCode }, ...extra });
    },
    async register(alias = `Tester ${++counter}`) {
      const r = await h.signInApple(`T:_test${++counter}`, alias);
      if (r.status !== 200) throw new Error(`sign-in failed: ${JSON.stringify(r.body)}`);
      return r.body.playerId as string;
    },
    async legacy(nickname) {
      const id = `legacy${String(++counter).padStart(16, "0")}`;
      await h.env.DB.prepare("INSERT INTO players (id, nickname, created_at, updated_at) VALUES (?, ?, ?, ?)")
        .bind(id, nickname, h.now, h.now)
        .run();
      return id;
    },
    game(playerId, over = {}) {
      return {
        playerId,
        platform: "ios",
        appVersion: "1.9 (1)",
        score: 1200,
        lines: 40,
        moves: 120,
        durationSeconds: 600,
        gameId: `00000000-0000-4000-8000-${String(++counter).padStart(12, "0")}`,
        endedAt: Math.floor(h.now / 1000) - 30,
        ...over,
      };
    },
    submit(game) {
      return h.call("POST", "/v1/scores", game);
    },
  };
  return h;
}
