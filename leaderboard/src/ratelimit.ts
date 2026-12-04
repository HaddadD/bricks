// Per-IP rate limits in KV. IPs are never stored: the key holds a SHA-256 of the IP with a
// random salt that changes every UTC day and is itself deleted from KV after two days,
// after which nobody (us included) can link a hash to an address.
//
// KV is eventually consistent and allows about one write a second per key, so these
// counts are approximate (a burst spread over several Cloudflare locations can overshoot
// a little). They're a brake on floods; the exact per-player limit lives in D1.

import { sha256, toHex } from "./bytes";

export type Bucket = "register" | "attest" | "scores" | "account";

/** Requests per IP per hour. Override any with env LIMIT_IP_<BUCKET>_PER_HOUR. */
export const IP_LIMITS_PER_HOUR: Record<Bucket, number> = {
  register: 10, // new players
  attest: 30, // challenges + attestations
  scores: 120, // score submissions (generous: a school's Wi-Fi shares one IP)
  account: 30, // renames + deletes
};

const SALT_TTL_SECONDS = 2 * 24 * 3600;
const HOUR_SECONDS = 3600;

export function limitFor(bucket: Bucket, env: Record<string, unknown>): number {
  const v = Number(env[`LIMIT_IP_${bucket.toUpperCase()}_PER_HOUR`]);
  return Number.isFinite(v) && v > 0 ? v : IP_LIMITS_PER_HOUR[bucket];
}

async function dailySalt(kv: KVNamespace, nowMs: number): Promise<string> {
  const key = `salt:${new Date(nowMs).toISOString().slice(0, 10)}`;
  const existing = await kv.get(key);
  if (existing) return existing;
  const salt = toHex(crypto.getRandomValues(new Uint8Array(16)));
  await kv.put(key, salt, { expirationTtl: SALT_TTL_SECONDS });
  return salt;
}

export async function ipHash(kv: KVNamespace, ip: string, nowMs: number): Promise<string> {
  const salt = await dailySalt(kv, nowMs);
  return toHex(await sha256(`${salt}|${ip}`)).slice(0, 32);
}

/**
 * Counts one request against the IP's hourly allowance for `bucket`. Returns false when
 * the allowance is used up. Fails open if KV itself fails (e.g. its daily write quota).
 */
export async function allowIp(
  kv: KVNamespace,
  ip: string,
  bucket: Bucket,
  limit: number,
  nowMs: number,
): Promise<boolean> {
  try {
    const hour = Math.floor(nowMs / 1000 / HOUR_SECONDS);
    const key = `rl:${bucket}:${hour}:${await ipHash(kv, ip, nowMs)}`;
    const count = Number((await kv.get(key)) ?? "0");
    if (count >= limit) return false;
    await kv.put(key, String(count + 1), { expirationTtl: HOUR_SECONDS + 120 });
    return true;
  } catch (e) {
    console.warn(`rate limiter unavailable: ${(e as Error).message}`);
    return true;
  }
}
