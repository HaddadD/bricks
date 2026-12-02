// Turns the "proof" member of a signed request into verified / unverified / rejected.
//
//   - A proof that is cryptographically wrong, for another request, another player or an
//     old counter is rejected outright (401): that is tampering, not a weak device.
//   - A proof that is genuine but weak (Play Integrity says the device is not certified)
//     or can't be checked right now (Google unreachable, no service account yet) makes
//     the request unverified, which the platform policy then allows or refuses.

import { AttestError, verifyAssertion } from "./appattest";
import { fromBase64, sha256, toBase64, toBase64Url } from "./bytes";
import { signedBytes } from "./canonical";
import { APPLE_PLATFORMS, type AppEnv, type Deps, type Platform, requiresAttestation, truthy } from "./env";
import { HttpError } from "./http";
import {
  checkIntegrityPayload,
  decodeIntegrityToken,
  IntegrityRejected,
  IntegrityUnavailable,
  type IntegrityVerdict,
} from "./playintegrity";

export type ProofKind = "appattest" | "playintegrity" | "none";

export interface ProofOutcome {
  verified: boolean;
  kind: ProofKind;
  verdict?: IntegrityVerdict;
  /** Why a proof didn't count, when it didn't. */
  note?: string;
}

const reject = (message: string) => new HttpError(401, "invalid_proof", message);

export async function checkProof(
  env: AppEnv,
  deps: Deps,
  body: Record<string, unknown>,
  playerId: string,
  platform: Platform,
): Promise<ProofOutcome> {
  const proof = body.proof;
  if (proof === undefined || proof === null) return { verified: false, kind: "none" };
  if (typeof proof !== "object" || Array.isArray(proof)) throw reject("proof must be an object.");
  const p = proof as Record<string, unknown>;

  switch (p.kind) {
    case "none":
      return { verified: false, kind: "none" };

    case "appattest": {
      if (!APPLE_PLATFORMS.includes(platform)) throw reject("App Attest proofs are for Apple platforms.");
      if (typeof p.keyId !== "string" || typeof p.assertion !== "string") {
        throw reject("An App Attest proof needs keyId and assertion.");
      }
      let keyId: string;
      try {
        keyId = toBase64(fromBase64(p.keyId));
      } catch {
        throw reject("keyId is not base64.");
      }
      const row = await env.DB.prepare(
        "SELECT player_id, public_key, counter, environment FROM attest_keys WHERE key_id = ?",
      )
        .bind(keyId)
        .first<{ player_id: string; public_key: string; counter: number; environment: string }>();
      if (!row) throw new HttpError(401, "unknown_key", "This App Attest key is not registered; attest it first.");
      if (row.player_id !== playerId) throw reject("This App Attest key belongs to another player.");
      if (row.environment === "development" && !truthy(env.ALLOW_DEV_ATTESTATION)) {
        throw reject("Development App Attest keys are not accepted.");
      }
      let assertion: Uint8Array;
      try {
        assertion = fromBase64(p.assertion);
      } catch {
        throw reject("assertion is not base64.");
      }
      let counter: number;
      try {
        counter = await verifyAssertion({
          assertion,
          clientData: signedBytes(body),
          publicKey: fromBase64(row.public_key),
          previousCounter: row.counter,
          appId: env.APPLE_APP_ID,
        });
      } catch (e) {
        if (e instanceof AttestError) throw reject(e.message);
        throw e;
      }
      // Compare-and-set, so two requests racing with one assertion can't both pass.
      const res = await env.DB.prepare(
        "UPDATE attest_keys SET counter = ?1, last_used_at = ?2 WHERE key_id = ?3 AND counter < ?1",
      )
        .bind(counter, deps.now(), keyId)
        .run();
      if (!res.meta.changes) throw reject("assertion counter did not increase");
      return { verified: true, kind: "appattest" };
    }

    case "playintegrity": {
      if (platform !== "android") throw reject("Play Integrity proofs are for Android.");
      if (typeof p.token !== "string" || p.token.length === 0 || p.token.length > 16384) {
        throw reject("A Play Integrity proof needs a token.");
      }
      const expected = toBase64Url(await sha256(signedBytes(body)));
      try {
        const payload = await decodeIntegrityToken(
          p.token,
          env.ANDROID_PACKAGE,
          env.GOOGLE_SA_JSON,
          deps.fetch,
          deps.now(),
        );
        const verdict = checkIntegrityPayload(payload, expected, env.ANDROID_PACKAGE, deps.now());
        if (!verdict.deviceOk) {
          return { verified: false, kind: "playintegrity", verdict, note: "device_integrity" };
        }
        return { verified: true, kind: "playintegrity", verdict };
      } catch (e) {
        if (e instanceof IntegrityRejected) throw reject(e.message);
        if (e instanceof IntegrityUnavailable) {
          console.warn(`Play Integrity unavailable: ${e.message}`);
          return { verified: false, kind: "playintegrity", note: "integrity_unavailable" };
        }
        throw e;
      }
    }

    default:
      throw reject('proof.kind must be "appattest", "playintegrity" or "none".');
  }
}

/** Throws 403 when the platform requires a proof and this request has none that counts. */
export function enforcePolicy(env: AppEnv, platform: Platform, outcome: ProofOutcome): void {
  if (!outcome.verified && requiresAttestation(env, platform)) {
    throw new HttpError(403, "attestation_required", `Submissions from ${platform} must be attested.`, {
      ...(outcome.note ? { reason: outcome.note } : {}),
    });
  }
}
