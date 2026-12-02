// A stand-in for Google's OAuth token endpoint and the Play Integrity decode endpoint.

import { enc, fromBase64, toBase64 } from "../src/bytes";
import type { IntegrityPayload } from "../src/playintegrity";

export const PACKAGE = "ca.wilsonlam.bricks";
const TOKEN_URI = "https://oauth2.googleapis.com/token";
const DECODE_URL = `https://playintegrity.googleapis.com/v1/${PACKAGE}:decodeIntegrityToken`;

export interface FakeGoogle {
  saJson: string;
  fetch: typeof fetch;
  /** Integrity token → the verdict Google returns for it. */
  verdicts: Map<string, IntegrityPayload>;
  tokenCalls: number;
  decodeCalls: number;
  lastClaims: Record<string, unknown> | null;
  /** Make the decode endpoint fail with this status. */
  decodeStatus: number;
}

export async function makeGoogle(): Promise<FakeGoogle> {
  const keys = (await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  )) as CryptoKeyPair;
  const pkcs8 = new Uint8Array((await crypto.subtle.exportKey("pkcs8", keys.privateKey)) as ArrayBuffer);
  const pem = `-----BEGIN PRIVATE KEY-----\n${toBase64(pkcs8).replace(/(.{64})/g, "$1\n")}\n-----END PRIVATE KEY-----\n`;
  const saJson = JSON.stringify({
    type: "service_account",
    project_id: "bricks-test",
    client_email: "leaderboard@bricks-test.iam.gserviceaccount.com",
    private_key: pem,
    token_uri: TOKEN_URI,
  });

  const g: FakeGoogle = {
    saJson,
    verdicts: new Map(),
    tokenCalls: 0,
    decodeCalls: 0,
    lastClaims: null,
    decodeStatus: 200,
    fetch: async (input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      if (url === TOKEN_URI) {
        g.tokenCalls++;
        const form = new URLSearchParams(String(init?.body));
        if (form.get("grant_type") !== "urn:ietf:params:oauth:grant-type:jwt-bearer") {
          return new Response("bad grant", { status: 400 });
        }
        const [h, c, s] = (form.get("assertion") ?? "").split(".");
        const ok = await crypto.subtle.verify(
          "RSASSA-PKCS1-v1_5",
          keys.publicKey,
          fromBase64(s!),
          enc.encode(`${h}.${c}`),
        );
        if (!ok) return new Response("bad signature", { status: 401 });
        g.lastClaims = JSON.parse(new TextDecoder().decode(fromBase64(c!)));
        return Response.json({ access_token: "ya29.test-token", expires_in: 3599, token_type: "Bearer" });
      }
      if (url === DECODE_URL) {
        g.decodeCalls++;
        if (new Headers(init?.headers).get("authorization") !== "Bearer ya29.test-token") {
          return new Response("unauthorized", { status: 401 });
        }
        if (g.decodeStatus !== 200) return new Response("error", { status: g.decodeStatus });
        const { integrityToken } = JSON.parse(String(init?.body)) as { integrityToken: string };
        const payload = g.verdicts.get(integrityToken);
        if (!payload) return Response.json({ error: { code: 400, message: "bad token" } }, { status: 400 });
        return Response.json({ tokenPayloadExternal: payload });
      }
      return new Response("unexpected fetch", { status: 599 });
    },
  };
  return g;
}

/** A verdict as Google returns it for a genuine app on a certified device. */
export function goodVerdict(requestHash: string, nowMs: number, over: Partial<IntegrityPayload> = {}): IntegrityPayload {
  return {
    requestDetails: { requestPackageName: PACKAGE, requestHash, timestampMillis: String(nowMs - 1000) },
    appIntegrity: { appRecognitionVerdict: "PLAY_RECOGNIZED", packageName: PACKAGE, versionCode: "17" },
    deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_DEVICE_INTEGRITY"] },
    accountDetails: { appLicensingVerdict: "LICENSED" },
    ...over,
  };
}
