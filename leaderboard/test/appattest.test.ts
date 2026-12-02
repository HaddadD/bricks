import { beforeAll, describe, expect, it } from "vitest";
import * as x509 from "@peculiar/x509";
import {
  APPLE_APP_ATTEST_ROOT_PEM,
  AttestError,
  extractNonce,
  verifyAssertion,
  verifyAttestation,
} from "../src/appattest";
import { enc, fromBase64, sha256, toBase64, toHex } from "../src/bytes";
import { decodeCbor } from "../src/cbor";
import { type FakeCA, FakeDevice, makeCA } from "./fake-appattest";
import { encodeCbor } from "./cbor-encode";

const APP_ID = "76C669ZZ43.ca.wilsonlam.bricks";
const NOW = Date.UTC(2026, 11, 2, 12);

let ca: FakeCA;
let otherCa: FakeCA;

beforeAll(async () => {
  ca = await makeCA("Test", NOW);
  otherCa = await makeCA("Impostor", NOW);
});

async function attest(device: FakeDevice, opts: Parameters<FakeDevice["attest"]>[1], extra: Partial<Parameters<typeof verifyAttestation>[0]> = {}) {
  const attestationObject = fromBase64(await device.attest(ca, { now: NOW, ...opts }));
  return verifyAttestation({
    keyId: device.keyId,
    attestationObject,
    challenge: opts.challenge,
    appId: APP_ID,
    allowDevelopment: false,
    rootsPem: [ca.rootPem],
    now: new Date(NOW),
    ...extra,
  });
}

describe("Apple root", () => {
  it("embeds Apple's App Attestation Root CA", async () => {
    const root = new x509.X509Certificate(APPLE_APP_ATTEST_ROOT_PEM);
    expect(root.subject).toContain("Apple App Attestation Root CA");
    const fp = toHex(new Uint8Array(await root.getThumbprint("SHA-256")));
    expect(fp).toBe("1cb9823ba28ba6ad2d33a006941de2ae4f513ef1d4e831b9f7e0fa7b6242c932");
  });
});

describe("App Attest attestation", () => {
  it("accepts a well-formed attestation and returns the public key", async () => {
    const d = await FakeDevice.create(APP_ID);
    const r = await attest(d, { appId: APP_ID, challenge: "challenge-1" });
    expect(r.environment).toBe("production");
    expect(r.publicKey.length).toBe(65);
    expect(toBase64(await sha256(r.publicKey))).toBe(d.keyId);
    expect(r.receipt).toEqual(new Uint8Array([1, 2, 3]));
  });

  it("rejects a chain from another root", async () => {
    const d = await FakeDevice.create(APP_ID);
    const obj = fromBase64(await d.attest(otherCa, { appId: APP_ID, challenge: "c", now: NOW }));
    await expect(
      verifyAttestation({ keyId: d.keyId, attestationObject: obj, challenge: "c", appId: APP_ID, allowDevelopment: false, rootsPem: [ca.rootPem], now: new Date(NOW) }),
    ).rejects.toThrow(/root|chain/);
  });

  it("rejects the synthetic chain against Apple's real root", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(
      attest(d, { appId: APP_ID, challenge: "c" }, { rootsPem: [APPLE_APP_ATTEST_ROOT_PEM] }),
    ).rejects.toThrow(AttestError);
  });

  it("rejects an expired chain", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(
      attest(d, { appId: APP_ID, challenge: "c" }, { now: new Date(NOW + 400 * 86400_000) }),
    ).rejects.toThrow(/chain/);
  });

  it("binds the nonce to authData and the challenge", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", tamper: "nonce" })).rejects.toThrow(/nonce/);
    const d2 = await FakeDevice.create(APP_ID);
    const obj = fromBase64(await d2.attest(ca, { appId: APP_ID, challenge: "issued", now: NOW }));
    await expect(
      verifyAttestation({ keyId: d2.keyId, attestationObject: obj, challenge: "another", appId: APP_ID, allowDevelopment: false, rootsPem: [ca.rootPem], now: new Date(NOW) }),
    ).rejects.toThrow(/nonce/);
  });

  it("requires the certificate key to hash to keyId", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", tamper: "keyId" })).rejects.toThrow(/keyId/);
  });

  it("requires the credential ID to be keyId", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", tamper: "credentialId" })).rejects.toThrow(/credential ID/);
  });

  it("checks rpIdHash against the App ID", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: "ABCDE12345.com.example.other", challenge: "c" })).rejects.toThrow(/rpIdHash/);
  });

  it("accepts any App ID in a comma-separated list (the Watch app has its own)", async () => {
    const watch = "76C669ZZ43.ca.wilsonlam.bricks.watchkitapp";
    const d = await FakeDevice.create(watch);
    const r = await attest(d, { appId: watch, challenge: "c" }, { appId: `${APP_ID}, ${watch}` });
    expect(r.environment).toBe("production");
    const other = await FakeDevice.create("ABCDE12345.com.example.other");
    await expect(
      attest(other, { appId: "ABCDE12345.com.example.other", challenge: "c" }, { appId: `${APP_ID},${watch}` }),
    ).rejects.toThrow(/rpIdHash/);
  });

  it("requires counter 0", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", counter: 1 })).rejects.toThrow(/counter/);
  });

  it("requires fmt apple-appattest", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", tamper: "fmt" })).rejects.toThrow(/fmt/);
  });

  it("accepts development keys only when allowed", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", aaguid: "appattestdevelop" })).rejects.toThrow(/development/);
    const d2 = await FakeDevice.create(APP_ID);
    const r = await attest(d2, { appId: APP_ID, challenge: "c", aaguid: "appattestdevelop" }, { allowDevelopment: true });
    expect(r.environment).toBe("development");
  });

  it("rejects an unknown aaguid", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(attest(d, { appId: APP_ID, challenge: "c", aaguid: "somethingelse" })).rejects.toThrow(/aaguid/);
  });

  it("rejects garbage", async () => {
    const d = await FakeDevice.create(APP_ID);
    await expect(
      verifyAttestation({ keyId: d.keyId, attestationObject: enc.encode("not cbor at all"), challenge: "c", appId: APP_ID, allowDevelopment: false, rootsPem: [ca.rootPem], now: new Date(NOW) }),
    ).rejects.toThrow(AttestError);
  });

  it("reads the nonce extension", () => {
    const nonce = new Uint8Array(32).fill(9);
    const ext = new Uint8Array([0x30, 0x24, 0xa1, 0x22, 0x04, 0x20, ...nonce]);
    expect(extractNonce(ext)).toEqual(nonce);
  });
});

describe("App Attest assertions", () => {
  async function keyOf(d: FakeDevice) {
    return (await attest(d, { appId: APP_ID, challenge: "c" })).publicKey;
  }

  it("verifies a signature over the client data and returns the counter", async () => {
    const d = await FakeDevice.create(APP_ID);
    const publicKey = await keyOf(d);
    const data = enc.encode('{"a":1}');
    const counter = await verifyAssertion({ assertion: fromBase64(await d.assert(data)), clientData: data, publicKey, previousCounter: 0, appId: APP_ID });
    expect(counter).toBe(1);
  });

  it("requires the counter to increase", async () => {
    const d = await FakeDevice.create(APP_ID);
    const publicKey = await keyOf(d);
    const data = enc.encode("x");
    const a5 = fromBase64(await d.assert(data, { counter: 5 }));
    expect(await verifyAssertion({ assertion: a5, clientData: data, publicKey, previousCounter: 4, appId: APP_ID })).toBe(5);
    await expect(verifyAssertion({ assertion: a5, clientData: data, publicKey, previousCounter: 5, appId: APP_ID })).rejects.toThrow(/counter/);
    await expect(verifyAssertion({ assertion: a5, clientData: data, publicKey, previousCounter: 9, appId: APP_ID })).rejects.toThrow(/counter/);
  });

  it("rejects an assertion over different data", async () => {
    const d = await FakeDevice.create(APP_ID);
    const publicKey = await keyOf(d);
    const a = fromBase64(await d.assert(enc.encode('{"score":10}')));
    await expect(verifyAssertion({ assertion: a, clientData: enc.encode('{"score":99999}'), publicKey, previousCounter: 0, appId: APP_ID })).rejects.toThrow(/signature/);
  });

  it("rejects another device's key", async () => {
    const d = await FakeDevice.create(APP_ID);
    const other = await FakeDevice.create(APP_ID);
    const publicKey = await keyOf(other);
    const data = enc.encode("x");
    await expect(verifyAssertion({ assertion: fromBase64(await d.assert(data)), clientData: data, publicKey, previousCounter: 0, appId: APP_ID })).rejects.toThrow(/signature/);
  });

  it("checks rpIdHash", async () => {
    const d = await FakeDevice.create(APP_ID);
    const publicKey = await keyOf(d);
    const data = enc.encode("x");
    const a = fromBase64(await d.assert(data, { appId: "ABCDE12345.com.example.other" }));
    await expect(verifyAssertion({ assertion: a, clientData: data, publicKey, previousCounter: 0, appId: APP_ID })).rejects.toThrow(/rpIdHash/);
  });

  it("rejects a tampered signature", async () => {
    const d = await FakeDevice.create(APP_ID);
    const publicKey = await keyOf(d);
    const data = enc.encode("x");
    const m = decodeCbor(fromBase64(await d.assert(data))) as Map<string, Uint8Array>;
    const sig = m.get("signature")!;
    sig[sig.length - 1]! ^= 1;
    const tampered = encodeCbor(new Map([["signature", sig], ["authenticatorData", m.get("authenticatorData")!]]));
    await expect(verifyAssertion({ assertion: tampered, clientData: data, publicKey, previousCounter: 0, appId: APP_ID })).rejects.toThrow(/signature/);
  });
});
