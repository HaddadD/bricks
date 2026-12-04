import { beforeEach, describe, expect, it } from "vitest";
import {
  checkIntegrityPayload,
  decodeIntegrityToken,
  IntegrityRejected,
  IntegrityUnavailable,
  PLAY_INTEGRITY_SCOPE,
  resetGoogleTokenCache,
} from "../src/playintegrity";
import { type FakeGoogle, goodVerdict, makeGoogle, PACKAGE } from "./fake-google";

const NOW = Date.UTC(2026, 11, 2, 12);
const HASH = "n4bQgYhMfWWaL-qgxVrQFaO_TxsrC4Is0V1sFbDwCgg";

let g: FakeGoogle;
beforeEach(async () => {
  resetGoogleTokenCache();
  g = await makeGoogle();
});

describe("Play Integrity decode", () => {
  it("signs a service-account JWT, gets a token and decodes", async () => {
    g.verdicts.set("tok", goodVerdict(HASH, NOW));
    const p = await decodeIntegrityToken("tok", PACKAGE, g.saJson, g.fetch, NOW);
    expect(p.deviceIntegrity?.deviceRecognitionVerdict).toEqual(["MEETS_DEVICE_INTEGRITY"]);
    expect(g.lastClaims).toMatchObject({
      iss: "leaderboard@bricks-test.iam.gserviceaccount.com",
      scope: PLAY_INTEGRITY_SCOPE,
      aud: "https://oauth2.googleapis.com/token",
      iat: NOW / 1000,
      exp: NOW / 1000 + 3600,
    });
  });

  it("reuses the OAuth token until it nearly expires", async () => {
    g.verdicts.set("tok", goodVerdict(HASH, NOW));
    await decodeIntegrityToken("tok", PACKAGE, g.saJson, g.fetch, NOW);
    await decodeIntegrityToken("tok", PACKAGE, g.saJson, g.fetch, NOW + 30 * 60_000);
    expect(g.tokenCalls).toBe(1);
    await decodeIntegrityToken("tok", PACKAGE, g.saJson, g.fetch, NOW + 59 * 60_000);
    expect(g.tokenCalls).toBe(2);
    expect(g.decodeCalls).toBe(3);
  });

  it("is unavailable without a service account", async () => {
    await expect(decodeIntegrityToken("tok", PACKAGE, undefined, g.fetch, NOW)).rejects.toThrow(IntegrityUnavailable);
    await expect(decodeIntegrityToken("tok", PACKAGE, "{nope", g.fetch, NOW)).rejects.toThrow(IntegrityUnavailable);
  });

  it("treats a 400 from Google as a bad token and a 5xx as unavailable", async () => {
    await expect(decodeIntegrityToken("unknown", PACKAGE, g.saJson, g.fetch, NOW)).rejects.toThrow(IntegrityRejected);
    g.decodeStatus = 503;
    await expect(decodeIntegrityToken("tok", PACKAGE, g.saJson, g.fetch, NOW)).rejects.toThrow(IntegrityUnavailable);
  });
});

describe("Play Integrity verdict checks", () => {
  it("passes a genuine device", () => {
    const v = checkIntegrityPayload(goodVerdict(HASH, NOW), HASH, PACKAGE, NOW);
    expect(v).toEqual({ deviceOk: true, device: ["MEETS_DEVICE_INTEGRITY"], app: "PLAY_RECOGNIZED", licensing: "LICENSED" });
  });

  it("accepts a classic-request nonce, padded or not", () => {
    const p = goodVerdict(HASH, NOW);
    p.requestDetails = { requestPackageName: PACKAGE, nonce: `${HASH}=`, timestampMillis: NOW - 5000 };
    expect(checkIntegrityPayload(p, HASH, PACKAGE, NOW).deviceOk).toBe(true);
  });

  it("does not require PLAY_RECOGNIZED (GitHub APKs) but records it", () => {
    const p = goodVerdict(HASH, NOW, {
      appIntegrity: { appRecognitionVerdict: "UNRECOGNIZED_VERSION", packageName: PACKAGE },
      accountDetails: { appLicensingVerdict: "UNLICENSED" },
    });
    const v = checkIntegrityPayload(p, HASH, PACKAGE, NOW);
    expect(v.deviceOk).toBe(true);
    expect(v.app).toBe("UNRECOGNIZED_VERSION");
    expect(v.licensing).toBe("UNLICENSED");
  });

  it("accepts MEETS_STRONG_INTEGRITY", () => {
    const p = goodVerdict(HASH, NOW, { deviceIntegrity: { deviceRecognitionVerdict: ["MEETS_STRONG_INTEGRITY"] } });
    expect(checkIntegrityPayload(p, HASH, PACKAGE, NOW).deviceOk).toBe(true);
  });

  it("flags a device without MEETS_DEVICE_INTEGRITY", () => {
    for (const verdicts of [[], ["MEETS_BASIC_INTEGRITY"], ["MEETS_VIRTUAL_INTEGRITY"]]) {
      const p = goodVerdict(HASH, NOW, { deviceIntegrity: { deviceRecognitionVerdict: verdicts } });
      expect(checkIntegrityPayload(p, HASH, PACKAGE, NOW).deviceOk).toBe(false);
    }
    const p = goodVerdict(HASH, NOW, { deviceIntegrity: {} });
    expect(checkIntegrityPayload(p, HASH, PACKAGE, NOW).deviceOk).toBe(false);
  });

  it("rejects a verdict for another request", () => {
    expect(() => checkIntegrityPayload(goodVerdict("other-hash", NOW), HASH, PACKAGE, NOW)).toThrow(/another request/);
    const p = goodVerdict(HASH, NOW);
    delete p.requestDetails!.requestHash;
    expect(() => checkIntegrityPayload(p, HASH, PACKAGE, NOW)).toThrow(/another request/);
  });

  it("rejects a verdict for another package", () => {
    const p = goodVerdict(HASH, NOW);
    p.requestDetails!.requestPackageName = "com.example.cheat";
    expect(() => checkIntegrityPayload(p, HASH, PACKAGE, NOW)).toThrow(/package/);
  });

  it("rejects a stale or future verdict", () => {
    const old = goodVerdict(HASH, NOW);
    old.requestDetails!.timestampMillis = String(NOW - 5 * 60_000 - 1);
    expect(() => checkIntegrityPayload(old, HASH, PACKAGE, NOW)).toThrow(/fresh/);
    const future = goodVerdict(HASH, NOW);
    future.requestDetails!.timestampMillis = String(NOW + 5 * 60_000);
    expect(() => checkIntegrityPayload(future, HASH, PACKAGE, NOW)).toThrow(/fresh/);
    const none = goodVerdict(HASH, NOW);
    delete none.requestDetails!.timestampMillis;
    expect(() => checkIntegrityPayload(none, HASH, PACKAGE, NOW)).toThrow(/timestamp/);
  });

  it("rejects a payload without requestDetails", () => {
    expect(() => checkIntegrityPayload({}, HASH, PACKAGE, NOW)).toThrow(IntegrityRejected);
  });
});
