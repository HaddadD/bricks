// Bindings, secrets, settings and injectable dependencies.

import { UNVERIFIED_DEFAULTS } from "./plausibility";

export interface AppEnv {
  DB: D1Database;
  KV: KVNamespace;
  APPLE_APP_ID: string;
  ANDROID_PACKAGE: string;
  /** Comma-separated platforms that must send a valid proof. */
  REQUIRE_ATTESTATION?: string;
  /** "1"/"true" accepts App Attest keys from the development environment. */
  ALLOW_DEV_ATTESTATION?: string;
  // Secrets
  ADMIN_TOKEN?: string;
  GOOGLE_SA_JSON?: string;
  // Optional overrides (see plausibility.ts and ratelimit.ts)
  UNVERIFIED_MAX_POINTS_PER_MOVE?: string;
  UNVERIFIED_MIN_SECONDS_PER_MOVE?: string;
  UNVERIFIED_SUBMIT_INTERVAL_SECONDS?: string;
  [key: string]: unknown;
}

/** What the tests swap out. */
export interface Deps {
  now(): number;
  /** Trust anchors for App Attest (PEM). Production: Apple's root only. */
  appleRootsPem: string[];
  /** Outbound fetch, for Google. */
  fetch: typeof fetch;
}

export const PLATFORMS = ["ios", "ipados", "macos", "tvos", "visionos", "watchos", "android"] as const;
export type Platform = (typeof PLATFORMS)[number];
export const APPLE_PLATFORMS: readonly Platform[] = ["ios", "ipados", "macos", "tvos", "visionos", "watchos"];

export function isPlatform(p: unknown): p is Platform {
  return typeof p === "string" && (PLATFORMS as readonly string[]).includes(p);
}

export function truthy(v: unknown): boolean {
  return typeof v === "string" && /^(1|true|yes|on)$/i.test(v.trim());
}

/** REQUIRE_ATTESTATION is a comma-separated list of platforms, or "all" for every one. */
export function requiresAttestation(env: AppEnv, platform: Platform): boolean {
  const listed = (env.REQUIRE_ATTESTATION ?? "").split(",").map((s) => s.trim().toLowerCase());
  return listed.includes("all") || listed.includes(platform);
}

function num(v: unknown, fallback: number): number {
  const n = Number(v);
  return typeof v === "string" && v.trim() !== "" && Number.isFinite(n) && n > 0 ? n : fallback;
}

export function unverifiedSettings(env: AppEnv) {
  return {
    maxPointsPerMove: num(env.UNVERIFIED_MAX_POINTS_PER_MOVE, UNVERIFIED_DEFAULTS.maxPointsPerMove),
    minSecondsPerMove: num(env.UNVERIFIED_MIN_SECONDS_PER_MOVE, UNVERIFIED_DEFAULTS.minSecondsPerMove),
    submitIntervalSeconds: num(
      env.UNVERIFIED_SUBMIT_INTERVAL_SECONDS,
      UNVERIFIED_DEFAULTS.submitIntervalSeconds,
    ),
  };
}
