// Google Play Integrity: the Worker asks Google to decrypt and verify an integrity token
// (decodeIntegrityToken), authenticating as a service account with a self-signed RS256
// JWT. https://developer.android.com/google/play/integrity/verdicts

import { enc, fromBase64, toBase64Url } from "./bytes";

export const PLAY_INTEGRITY_SCOPE = "https://www.googleapis.com/auth/playintegrity";
/** A token's request must be this recent. */
export const MAX_TOKEN_AGE_MS = 5 * 60 * 1000;
/** ...and may be this far in the future, for clock skew between Google and us. */
const MAX_FUTURE_SKEW_MS = 60 * 1000;

export class IntegrityUnavailable extends Error {
  // Google or our configuration failed: not the client's fault.
  constructor(message: string) {
    super(message);
    this.name = "IntegrityUnavailable";
  }
}

export class IntegrityRejected extends Error {
  // The token is malformed, for another request, another app or too old.
  constructor(message: string) {
    super(message);
    this.name = "IntegrityRejected";
  }
}

interface ServiceAccount {
  client_email: string;
  private_key: string;
  token_uri?: string;
}

function pemToDer(pem: string): Uint8Array {
  const b64 = pem.replace(/-----(BEGIN|END) [A-Z ]+-----/g, "").replace(/\s+/g, "");
  return fromBase64(b64);
}

/** Signs a service-account JWT for Google's OAuth token endpoint (RFC 7523). */
export async function signServiceAccountJwt(sa: ServiceAccount, nowMs: number): Promise<string> {
  const iat = Math.floor(nowMs / 1000);
  const header = { alg: "RS256", typ: "JWT" };
  const claims = {
    iss: sa.client_email,
    scope: PLAY_INTEGRITY_SCOPE,
    aud: sa.token_uri ?? "https://oauth2.googleapis.com/token",
    iat,
    exp: iat + 3600,
  };
  const signingInput = `${toBase64Url(enc.encode(JSON.stringify(header)))}.${toBase64Url(
    enc.encode(JSON.stringify(claims)),
  )}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, enc.encode(signingInput));
  return `${signingInput}.${toBase64Url(new Uint8Array(sig))}`;
}

let cachedToken: { token: string; expiresAt: number; email: string } | null = null;

/** Test hook: forget the cached OAuth token. */
export function resetGoogleTokenCache(): void {
  cachedToken = null;
}

async function accessToken(saJson: string, fetcher: typeof fetch, nowMs: number): Promise<string> {
  let sa: ServiceAccount;
  try {
    sa = JSON.parse(saJson) as ServiceAccount;
  } catch {
    throw new IntegrityUnavailable("GOOGLE_SA_JSON is not valid JSON");
  }
  if (!sa.client_email || !sa.private_key) {
    throw new IntegrityUnavailable("GOOGLE_SA_JSON lacks client_email or private_key");
  }
  if (cachedToken && cachedToken.email === sa.client_email && cachedToken.expiresAt > nowMs + 60_000) {
    return cachedToken.token;
  }
  const assertion = await signServiceAccountJwt(sa, nowMs);
  const res = await fetcher(sa.token_uri ?? "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }).toString(),
  });
  if (!res.ok) throw new IntegrityUnavailable(`Google token endpoint returned ${res.status}`);
  const body = (await res.json()) as { access_token?: string; expires_in?: number };
  if (!body.access_token) throw new IntegrityUnavailable("Google token endpoint returned no token");
  cachedToken = {
    token: body.access_token,
    expiresAt: nowMs + (body.expires_in ?? 3600) * 1000,
    email: sa.client_email,
  };
  return body.access_token;
}

/** The parts of tokenPayloadExternal the leaderboard reads. */
export interface IntegrityPayload {
  requestDetails?: {
    requestPackageName?: string;
    requestHash?: string;
    nonce?: string;
    timestampMillis?: string | number;
  };
  appIntegrity?: {
    appRecognitionVerdict?: string;
    packageName?: string;
    versionCode?: string;
  };
  deviceIntegrity?: { deviceRecognitionVerdict?: string[] };
  accountDetails?: { appLicensingVerdict?: string };
}

export async function decodeIntegrityToken(
  token: string,
  packageName: string,
  saJson: string | undefined,
  fetcher: typeof fetch,
  nowMs: number,
): Promise<IntegrityPayload> {
  if (!saJson) throw new IntegrityUnavailable("GOOGLE_SA_JSON is not set");
  const bearer = await accessToken(saJson, fetcher, nowMs);
  const res = await fetcher(
    `https://playintegrity.googleapis.com/v1/${encodeURIComponent(packageName)}:decodeIntegrityToken`,
    {
      method: "POST",
      headers: { authorization: `Bearer ${bearer}`, "content-type": "application/json" },
      body: JSON.stringify({ integrityToken: token }),
    },
  );
  if (res.status === 400) throw new IntegrityRejected("Google could not decode the integrity token");
  if (!res.ok) throw new IntegrityUnavailable(`decodeIntegrityToken returned ${res.status}`);
  const body = (await res.json()) as { tokenPayloadExternal?: IntegrityPayload };
  if (!body.tokenPayloadExternal) throw new IntegrityUnavailable("decodeIntegrityToken returned no payload");
  return body.tokenPayloadExternal;
}

export interface IntegrityVerdict {
  /** The device passed: MEETS_DEVICE_INTEGRITY (or MEETS_STRONG_INTEGRITY). */
  deviceOk: boolean;
  device: string[];
  /** Recorded but not required: GitHub APKs are signed with a different key. */
  app: string;
  licensing: string;
}

const stripPad = (s: string) => s.replace(/=+$/, "");

/**
 * Checks a decoded payload against the request it should be bound to. Throws
 * IntegrityRejected when the token belongs to another request, app or time; returns the
 * verdict otherwise, leaving it to the caller what a device verdict below
 * MEETS_DEVICE_INTEGRITY means.
 */
export function checkIntegrityPayload(
  p: IntegrityPayload,
  expectedHash: string,
  packageName: string,
  nowMs: number,
): IntegrityVerdict {
  const rd = p.requestDetails;
  if (!rd) throw new IntegrityRejected("verdict has no requestDetails");
  if (rd.requestPackageName !== packageName) throw new IntegrityRejected("verdict is for another package");
  const bound = rd.requestHash ?? rd.nonce;
  if (!bound || stripPad(bound) !== stripPad(expectedHash)) {
    throw new IntegrityRejected("verdict is for another request");
  }
  const ts = Number(rd.timestampMillis);
  if (!Number.isFinite(ts)) throw new IntegrityRejected("verdict has no timestamp");
  if (nowMs - ts > MAX_TOKEN_AGE_MS || ts - nowMs > MAX_FUTURE_SKEW_MS) {
    throw new IntegrityRejected("verdict is not fresh");
  }
  const device = p.deviceIntegrity?.deviceRecognitionVerdict ?? [];
  return {
    deviceOk: device.includes("MEETS_DEVICE_INTEGRITY") || device.includes("MEETS_STRONG_INTEGRITY"),
    device,
    app: p.appIntegrity?.appRecognitionVerdict ?? "UNEVALUATED",
    licensing: p.accountDetails?.appLicensingVerdict ?? "UNEVALUATED",
  };
}
