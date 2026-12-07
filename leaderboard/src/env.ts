// Bindings, secrets, settings and injectable dependencies.

export interface AppEnv {
  DB: D1Database;
  KV: KVNamespace;
  /** Comma-separated bundle IDs a Game Center signature may name (the app and its Watch app). */
  APPLE_BUNDLE_IDS: string;
  /** The web OAuth client Play Games server auth codes are issued for. */
  GOOGLE_WEB_CLIENT_ID?: string;
  // Secrets
  ADMIN_TOKEN?: string;
  GOOGLE_WEB_CLIENT_SECRET?: string;
  // Optional overrides (see ratelimit.ts)
  [key: string]: unknown;
}

/** What the tests swap out. */
export interface Deps {
  now(): number;
  /** Outbound fetch, for Apple's certificates and Google. */
  fetch: typeof fetch;
}

export const PLATFORMS = ["ios", "ipados", "macos", "tvos", "visionos", "watchos", "android"] as const;
export type Platform = (typeof PLATFORMS)[number];
export const APPLE_PLATFORMS: readonly Platform[] = ["ios", "ipados", "macos", "tvos", "visionos", "watchos"];

export function isPlatform(p: unknown): p is Platform {
  return typeof p === "string" && (PLATFORMS as readonly string[]).includes(p);
}

export function bundleIds(env: AppEnv): string[] {
  return (env.APPLE_BUNDLE_IDS ?? "").split(",").map((s) => s.trim()).filter(Boolean);
}
