// Stand-ins for Apple's Game Center signing certificate and Google's OAuth token endpoint
// plus the Play Games players/me API.

import * as x509 from "@peculiar/x509";
import { concat, enc, toBase64 } from "../src/bytes";
import { GOOGLE_TOKEN_URL, PLAY_GAMES_ME_URL } from "../src/identity";

x509.cryptoProvider.set(crypto);

export const GC_CERT_URL = "https://static.gc.apple.com/public-key/gc-test-1.cer";
export const GC_REDIRECT_URL = "https://www.apple.com/redirect/gc-test-1.cer";
export const WEB_CLIENT_ID = "1017526365047-test.apps.googleusercontent.com";
export const WEB_CLIENT_SECRET = "test-web-client-secret";

const RSA = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" } as const;

export interface FakeServices {
  fetch: typeof fetch;
  /** Signs like GKLocalPlayer.fetchItems(forIdentityVerificationSignature:). */
  gameCenter(
    teamPlayerId: string,
    opts: { now: number; bundleId?: string; url?: string; key?: CryptoKey },
  ): Promise<Record<string, unknown>>;
  /** A one-time Play Games server auth code for this player. */
  playGamesCode(playerId: string, displayName: string): string;
  /** Make the next calls to Google fail with this HTTP status (0 = off). */
  googleStatus: number;
  certFetches: number;
  otherKey: CryptoKey;
}

let codeCounter = 0;

export async function makeServices(nowMs: number): Promise<FakeServices> {
  const gen = () => crypto.subtle.generateKey({ ...RSA, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) }, true, ["sign", "verify"]) as Promise<CryptoKeyPair>;
  const keys = await gen();
  const other = await gen();
  const cert = await x509.X509CertificateGenerator.createSelfSigned({
    serialNumber: "01",
    name: "CN=Test Game Center Signing",
    notBefore: new Date(nowMs - 365 * 86400_000),
    notAfter: new Date(nowMs + 365 * 86400_000),
    keys,
    signingAlgorithm: RSA,
  });
  const der = new Uint8Array(cert.rawData);
  const codes = new Map<string, { playerId: string; displayName: string }>();
  const tokens = new Map<string, { playerId: string; displayName: string }>();

  const s: FakeServices = {
    googleStatus: 0,
    certFetches: 0,
    otherKey: other.privateKey,
    fetch: async (input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      if (url === GC_CERT_URL) {
        s.certFetches++;
        return new Response(der, { headers: { "content-type": "application/pkix-cert" } });
      }
      if (url === GC_REDIRECT_URL) {
        // An apple.com address that sends the fetch on elsewhere. Followed, it would end at
        // a certificate (here, the real one, so only the redirect rule can refuse it).
        if (init?.redirect === "manual") return new Response(null, { status: 302, headers: { location: "https://evil.example/c.cer" } });
        return new Response(der, { headers: { "content-type": "application/pkix-cert" } });
      }
      if (url.startsWith("https://static.gc.apple.com/")) return new Response("not found", { status: 404 });
      if (s.googleStatus) return new Response("{}", { status: s.googleStatus });
      if (url === GOOGLE_TOKEN_URL) {
        const form = new URLSearchParams(String(init?.body));
        if (form.get("client_id") !== WEB_CLIENT_ID || form.get("client_secret") !== WEB_CLIENT_SECRET) {
          return Response.json({ error: "invalid_client" }, { status: 401 });
        }
        if (form.get("grant_type") !== "authorization_code" || form.get("redirect_uri") !== "") {
          return Response.json({ error: "invalid_request" }, { status: 400 });
        }
        const who = codes.get(form.get("code") ?? "");
        if (!who) return Response.json({ error: "invalid_grant" }, { status: 400 });
        codes.delete(form.get("code")!); // one use only, like Google's
        const token = `ya29.test-${++codeCounter}`;
        tokens.set(token, who);
        return Response.json({ access_token: token, token_type: "Bearer", expires_in: 3599 });
      }
      if (url === PLAY_GAMES_ME_URL) {
        const auth = new Headers(init?.headers).get("authorization") ?? "";
        const who = tokens.get(auth.replace(/^Bearer /, ""));
        if (!who) return Response.json({ error: { code: 401 } }, { status: 401 });
        return Response.json({ kind: "games#player", playerId: who.playerId, displayName: who.displayName });
      }
      return new Response("unexpected fetch", { status: 599 });
    },
    async gameCenter(teamPlayerId, opts) {
      const bundleId = opts.bundleId ?? "ca.wilsonlam.bricks";
      const salt = crypto.getRandomValues(new Uint8Array(32));
      const ts = new Uint8Array(8);
      new DataView(ts.buffer).setBigUint64(0, BigInt(opts.now), false);
      const data = concat(enc.encode(teamPlayerId), enc.encode(bundleId), ts, salt);
      const signature = new Uint8Array(await crypto.subtle.sign(RSA, opts.key ?? keys.privateKey, data));
      return {
        kind: "gamecenter",
        teamPlayerId,
        bundleId,
        publicKeyUrl: opts.url ?? GC_CERT_URL,
        signature: toBase64(signature),
        salt: toBase64(salt),
        timestamp: opts.now,
      };
    },
    playGamesCode(playerId, displayName) {
      const code = `4/0test-${++codeCounter}`;
      codes.set(code, { playerId, displayName });
      return code;
    },
  };
  return s;
}
