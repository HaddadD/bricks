// Who a player is: their Game Center or Google Play Games account, checked with Apple or
// Google rather than taken from the device. A game the app could send to Game Center or
// Play Games is a game the Worldwide board takes (Wilson, 2026-12-06), so being signed in
// to one of them is the whole test.
//
//   - Game Center: the app calls GKLocalPlayer.fetchItems(forIdentityVerificationSignature:)
//     and sends what it returns. Apple signs teamPlayerID + bundleID + timestamp + salt
//     with a key whose certificate lives on an apple.com URL; fetching it over HTTPS from
//     apple.com is what makes it Apple's.
//   - Play Games: the app asks for a one-time server auth code
//     (GamesSignInClient.requestServerSideAccess) for our web OAuth client; only a server
//     holding that client's secret can turn it into a token, and the token reads the
//     player from the Play Games API (players/me), name included.
//
// A proof that's wrong is IdentityRejected (401). Apple or Google being unreachable, or
// the server missing its Google settings, is IdentityUnavailable (503: try again later).

import * as x509 from "@peculiar/x509";
import { concat, enc, fromBase64 } from "./bytes";

x509.cryptoProvider.set(crypto);

export class IdentityRejected extends Error {}
export class IdentityUnavailable extends Error {}

/** How far a Game Center signature's timestamp may be from the server's clock. */
export const GAME_CENTER_MAX_SKEW_MS = 60 * 60 * 1000;

const TEAM_PLAYER_ID = /^[A-Za-z0-9:_\-.]{3,128}$/;

export interface GameCenterProof {
  teamPlayerId: string;
  bundleId: string;
  publicKeyUrl: string;
  signature: string; // base64
  salt: string; // base64
  timestamp: number; // ms since 1970, as GameKit returns it
}

export function parseGameCenter(p: Record<string, unknown>): GameCenterProof {
  const s = (k: string) => {
    const v = p[k];
    if (typeof v !== "string" || v.length === 0 || v.length > 4096) throw new IdentityRejected(`${k} is missing.`);
    return v;
  };
  const timestamp = p.timestamp;
  if (typeof timestamp !== "number" || !Number.isSafeInteger(timestamp) || timestamp < 0) {
    throw new IdentityRejected("timestamp must be an integer (milliseconds).");
  }
  const proof = {
    teamPlayerId: s("teamPlayerId"),
    bundleId: s("bundleId"),
    publicKeyUrl: s("publicKeyUrl"),
    signature: s("signature"),
    salt: s("salt"),
    timestamp,
  };
  if (!TEAM_PLAYER_ID.test(proof.teamPlayerId)) throw new IdentityRejected("teamPlayerId is malformed.");
  return proof;
}

/** Apple's signing certificates, by URL, for as long as this isolate lives. */
const appleKeys = new Map<string, { key: CryptoKey; notBefore: number; notAfter: number }>();

export function resetAppleKeyCache(): void {
  appleKeys.clear();
}

async function appleKey(url: string, fetcher: typeof fetch, now: number): Promise<CryptoKey> {
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    throw new IdentityRejected("publicKeyUrl is not a URL.");
  }
  if (u.protocol !== "https:" || !(u.hostname === "apple.com" || u.hostname.endsWith(".apple.com")) || u.port) {
    throw new IdentityRejected("publicKeyUrl must be an https apple.com address.");
  }
  const cached = appleKeys.get(u.href);
  if (cached && now >= cached.notBefore && now <= cached.notAfter) return cached.key;

  let res: Response;
  try {
    // Not followed: the apple.com check above holds only for the address itself, and a
    // redirect from any apple.com page would hand over a certificate anyone could hold.
    res = await fetcher(u.href, { redirect: "manual", cf: { cacheTtl: 86400, cacheEverything: true } } as RequestInit);
  } catch (e) {
    throw new IdentityUnavailable(`Apple certificate fetch failed: ${(e as Error).message}`);
  }
  if (res.status >= 500) throw new IdentityUnavailable(`Apple certificate fetch: HTTP ${res.status}`);
  if (res.status >= 300 && res.status < 400) throw new IdentityRejected("publicKeyUrl redirects elsewhere.");
  if (!res.ok) throw new IdentityRejected(`publicKeyUrl answered HTTP ${res.status}.`);
  let cert: x509.X509Certificate;
  try {
    cert = new x509.X509Certificate(new Uint8Array(await res.arrayBuffer()));
  } catch {
    throw new IdentityRejected("publicKeyUrl is not a certificate.");
  }
  const notBefore = cert.notBefore.getTime();
  const notAfter = cert.notAfter.getTime();
  if (now < notBefore || now > notAfter) throw new IdentityRejected("Apple's certificate is not valid now.");
  const key = await crypto.subtle.importKey(
    "spki",
    cert.publicKey.rawData,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"],
  );
  appleKeys.set(u.href, { key, notBefore, notAfter });
  return key;
}

/** Checks a Game Center identity signature and returns the team-scoped player ID. */
export async function verifyGameCenter(
  p: GameCenterProof,
  opts: { bundleIds: string[]; fetch: typeof fetch; now: number },
): Promise<string> {
  if (!opts.bundleIds.includes(p.bundleId)) throw new IdentityRejected("bundleId is not this app.");
  if (Math.abs(opts.now - p.timestamp) > GAME_CENTER_MAX_SKEW_MS) {
    throw new IdentityRejected("The Game Center signature is too old; sign in again.");
  }
  let signature: Uint8Array;
  let salt: Uint8Array;
  try {
    signature = fromBase64(p.signature);
    salt = fromBase64(p.salt);
  } catch {
    throw new IdentityRejected("signature and salt must be base64.");
  }
  const ts = new Uint8Array(8);
  new DataView(ts.buffer).setBigUint64(0, BigInt(p.timestamp), false);
  const data = concat(enc.encode(p.teamPlayerId), enc.encode(p.bundleId), ts, salt);
  const key = await appleKey(p.publicKeyUrl, opts.fetch, opts.now);
  const ok = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, signature, data);
  if (!ok) throw new IdentityRejected("The Game Center signature doesn't match.");
  return p.teamPlayerId;
}

export const GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token";
export const PLAY_GAMES_ME_URL = "https://games.googleapis.com/games/v1/players/me";

/** Trades a Play Games server auth code for the player's ID and gamer name. */
export async function verifyPlayGames(
  authCode: string,
  opts: { clientId?: string; clientSecret?: string; fetch: typeof fetch },
): Promise<{ playerId: string; displayName: string }> {
  if (!opts.clientId || !opts.clientSecret) {
    throw new IdentityUnavailable("GOOGLE_WEB_CLIENT_ID / GOOGLE_WEB_CLIENT_SECRET are not set.");
  }
  let tokenRes: Response;
  try {
    tokenRes = await opts.fetch(GOOGLE_TOKEN_URL, {
      method: "POST",
      headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        grant_type: "authorization_code",
        code: authCode,
        client_id: opts.clientId,
        client_secret: opts.clientSecret,
        redirect_uri: "",
      }).toString(),
    });
  } catch (e) {
    throw new IdentityUnavailable(`Google token exchange failed: ${(e as Error).message}`);
  }
  if (tokenRes.status >= 500) throw new IdentityUnavailable(`Google token exchange: HTTP ${tokenRes.status}`);
  const token = (await tokenRes.json().catch(() => ({}))) as { access_token?: string; error?: string };
  if (!tokenRes.ok || typeof token.access_token !== "string") {
    // invalid_client means our own settings are wrong, not the player's code.
    if (token.error === "invalid_client" || token.error === "unauthorized_client") {
      throw new IdentityUnavailable(`Google refused our OAuth client: ${token.error}`);
    }
    throw new IdentityRejected("Google turned down the Play Games auth code.");
  }

  let meRes: Response;
  try {
    meRes = await opts.fetch(PLAY_GAMES_ME_URL, { headers: { authorization: `Bearer ${token.access_token}` } });
  } catch (e) {
    throw new IdentityUnavailable(`Play Games players/me failed: ${(e as Error).message}`);
  }
  if (meRes.status >= 500) throw new IdentityUnavailable(`Play Games players/me: HTTP ${meRes.status}`);
  if (!meRes.ok) throw new IdentityRejected(`Play Games players/me: HTTP ${meRes.status}`);
  const me = (await meRes.json().catch(() => ({}))) as { playerId?: unknown; displayName?: unknown };
  if (typeof me.playerId !== "string" || !/^[A-Za-z0-9_\-]{1,128}$/.test(me.playerId)) {
    throw new IdentityRejected("Play Games returned no player.");
  }
  return { playerId: me.playerId, displayName: typeof me.displayName === "string" ? me.displayName : "" };
}
