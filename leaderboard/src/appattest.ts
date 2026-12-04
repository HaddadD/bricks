// Apple App Attest, verified per Apple's "Validating apps that connect to your server":
// https://developer.apple.com/documentation/devicecheck/validating-apps-that-connect-to-your-server
//
// Attestation (once per device key) proves the key lives in a genuine Apple device's
// Secure Enclave and belongs to this app. Assertions (one per request) prove that a
// request came from that key.

import * as x509 from "@peculiar/x509";
import { asBytes, decodeCbor, field } from "./cbor";
import { concat, derSignatureToRaw, enc, equalBytes, fromBase64, sha256 } from "./bytes";

x509.cryptoProvider.set(crypto);

/**
 * Apple App Attestation Root CA, from
 * https://www.apple.com/certificateauthority/Apple_App_Attestation_Root_CA.pem
 * SHA-256 fingerprint 1C:B9:82:3B:A2:8B:A6:AD:2D:33:A0:06:94:1D:E2:AE:
 *                     4F:51:3E:F1:D4:E8:31:B9:F7:E0:FA:7B:62:42:C9:32
 */
export const APPLE_APP_ATTEST_ROOT_PEM = `-----BEGIN CERTIFICATE-----
MIICITCCAaegAwIBAgIQC/O+DvHN0uD7jG5yH2IXmDAKBggqhkjOPQQDAzBSMSYw
JAYDVQQDDB1BcHBsZSBBcHAgQXR0ZXN0YXRpb24gUm9vdCBDQTETMBEGA1UECgwK
QXBwbGUgSW5jLjETMBEGA1UECAwKQ2FsaWZvcm5pYTAeFw0yMDAzMTgxODMyNTNa
Fw00NTAzMTUwMDAwMDBaMFIxJjAkBgNVBAMMHUFwcGxlIEFwcCBBdHRlc3RhdGlv
biBSb290IENBMRMwEQYDVQQKDApBcHBsZSBJbmMuMRMwEQYDVQQIDApDYWxpZm9y
bmlhMHYwEAYHKoZIzj0CAQYFK4EEACIDYgAERTHhmLW07ATaFQIEVwTtT4dyctdh
NbJhFs/Ii2FdCgAHGbpphY3+d8qjuDngIN3WVhQUBHAoMeQ/cLiP1sOUtgjqK9au
Yen1mMEvRq9Sk3Jm5X8U62H+xTD3FE9TgS41o0IwQDAPBgNVHRMBAf8EBTADAQH/
MB0GA1UdDgQWBBSskRBTM72+aEH/pwyp5frq5eWKoTAOBgNVHQ8BAf8EBAMCAQYw
CgYIKoZIzj0EAwMDaAAwZQIwQgFGnByvsiVbpTKwSga0kP0e8EeDS4+sQmTvb7vn
53O5+FRXgeLhpJ06ysC5PrOyAjEAp5U4xDgEgllF7En3VcE3iexZZtKeYnpqtijV
oyFraWVIyd/dganmrduC1bmTBGwD
-----END CERTIFICATE-----`;

/** The credCert extension carrying the attestation nonce. */
export const NONCE_EXTENSION_OID = "1.2.840.113635.100.8.2";

const AAGUID_PRODUCTION = concat(enc.encode("appattest"), new Uint8Array(7));
const AAGUID_DEVELOPMENT = enc.encode("appattestdevelop");

export class AttestError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "AttestError";
  }
}

function fail(message: string): never {
  throw new AttestError(message);
}

export interface AuthData {
  rpIdHash: Uint8Array;
  flags: number;
  counter: number;
  aaguid?: Uint8Array;
  credentialId?: Uint8Array;
}

export function parseAuthData(a: Uint8Array): AuthData {
  if (a.length < 37) fail("authenticator data too short");
  const counter = ((a[33]! << 24) >>> 0) + (a[34]! << 16) + (a[35]! << 8) + a[36]!;
  const out: AuthData = { rpIdHash: a.subarray(0, 32), flags: a[32]!, counter };
  if (a.length >= 55) {
    out.aaguid = a.subarray(37, 53);
    const len = (a[53]! << 8) | a[54]!;
    if (55 + len > a.length) fail("credential ID overruns authenticator data");
    out.credentialId = a.subarray(55, 55 + len);
  }
  return out;
}

/** Reads one DER TLV at `pos`, returning its tag, contents and the position after it. */
function derTLV(d: Uint8Array, pos: number): { tag: number; value: Uint8Array; end: number } {
  const tag = d[pos++];
  if (tag === undefined) fail("DER: unexpected end");
  let len = d[pos++];
  if (len === undefined) fail("DER: unexpected end");
  if (len & 0x80) {
    const n = len & 0x7f;
    if (n < 1 || n > 3) fail("DER: bad length");
    len = 0;
    for (let i = 0; i < n; i++) len = (len << 8) | (d[pos++] ?? fail("DER: unexpected end"));
  }
  if (pos + len > d.length) fail("DER: value overruns buffer");
  return { tag, value: d.subarray(pos, pos + len), end: pos + len };
}

/** The nonce inside the credCert extension: SEQUENCE { [1] EXPLICIT OCTET STRING }. */
export function extractNonce(extnValue: Uint8Array): Uint8Array {
  const seq = derTLV(extnValue, 0);
  if (seq.tag !== 0x30) fail("nonce extension is not a SEQUENCE");
  let pos = 0;
  while (pos < seq.value.length) {
    const item = derTLV(seq.value, pos);
    if (item.tag === 0xa1) {
      const octets = derTLV(item.value, 0);
      if (octets.tag !== 0x04) fail("nonce is not an OCTET STRING");
      return octets.value;
    }
    pos = item.end;
  }
  fail("nonce extension has no [1] element");
}

async function verifyIssuedBy(
  cert: x509.X509Certificate,
  issuer: x509.X509Certificate,
  now: Date,
): Promise<boolean> {
  if (cert.issuer !== issuer.subject) return false;
  try {
    return await cert.verify({ publicKey: issuer.publicKey, date: now, signatureOnly: false });
  } catch {
    return false;
  }
}

function isCA(cert: x509.X509Certificate): boolean {
  const bc = cert.getExtension(x509.BasicConstraintsExtension);
  return !!bc && bc.ca;
}

async function verifyChain(x5c: Uint8Array[], rootsPem: string[], now: Date): Promise<x509.X509Certificate> {
  if (x5c.length < 2) fail("x5c must hold the credential and intermediate certificates");
  let certs: x509.X509Certificate[];
  try {
    certs = x5c.map((der) => new x509.X509Certificate(der));
  } catch {
    fail("x5c contains an unreadable certificate");
  }
  const roots = rootsPem.map((pem) => new x509.X509Certificate(pem));
  for (let i = 0; i < certs.length - 1; i++) {
    if (!isCA(certs[i + 1]!)) fail("intermediate certificate is not a CA");
    if (!(await verifyIssuedBy(certs[i]!, certs[i + 1]!, now))) fail("certificate chain does not verify");
  }
  const top = certs[certs.length - 1]!;
  let anchored = false;
  for (const root of roots) {
    if (now < root.notBefore || now > root.notAfter) continue;
    if (await verifyIssuedBy(top, root, now)) {
      anchored = true;
      break;
    }
  }
  if (!anchored) fail("certificate chain does not lead to the App Attest root");
  return certs[0]!;
}

export interface AttestationInput {
  /** keyId as the device reports it: base64 of SHA-256(public key). */
  keyId: string;
  attestationObject: Uint8Array;
  /** The one-time challenge string the server issued. The client attests with
   *  clientDataHash = SHA-256(UTF-8 bytes of this string). */
  challenge: string;
  /** "<Team ID>.<bundle ID>", or several separated by commas (the app and its Watch app). */
  appId: string;
  allowDevelopment: boolean;
  rootsPem: string[];
  now: Date;
}

export interface AttestationResult {
  /** 65-byte uncompressed P-256 public key. */
  publicKey: Uint8Array;
  environment: "production" | "development";
  receipt: Uint8Array | null;
}

/** Any malformed input surfaces as an AttestError, never as a crash. */
async function asAttestError<T>(f: () => Promise<T>): Promise<T> {
  try {
    return await f();
  } catch (e) {
    if (e instanceof AttestError) throw e;
    throw new AttestError(`malformed: ${(e as Error)?.message ?? e}`);
  }
}

export function verifyAttestation(input: AttestationInput): Promise<AttestationResult> {
  return asAttestError(() => attestation(input));
}

async function attestation(input: AttestationInput): Promise<AttestationResult> {
  let keyIdBytes: Uint8Array;
  try {
    keyIdBytes = fromBase64(input.keyId);
  } catch {
    fail("keyId is not base64");
  }
  if (keyIdBytes.length !== 32) fail("keyId must be 32 bytes");

  let obj;
  try {
    obj = decodeCbor(input.attestationObject);
  } catch (e) {
    fail(`attestation object is not valid CBOR: ${(e as Error).message}`);
  }
  if (field(obj, "fmt") !== "apple-appattest") fail("fmt is not apple-appattest");
  const attStmt = field(obj, "attStmt");
  const authData = asBytes(field(obj, "authData"), "authData");
  const x5cRaw = field(attStmt, "x5c");
  if (!Array.isArray(x5cRaw)) fail("x5c is missing");
  const x5c = x5cRaw.map((c) => asBytes(c, "x5c certificate"));
  const receiptRaw = field(attStmt, "receipt");

  // 1. The certificate chain leads to Apple's App Attest root.
  const leaf = await verifyChain(x5c, input.rootsPem, input.now);

  // 2–4. nonce = SHA256(authData || SHA256(challenge)) must equal the credCert extension.
  const clientDataHash = await sha256(input.challenge);
  const nonce = await sha256(concat(authData, clientDataHash));
  const ext = leaf.getExtension(NONCE_EXTENSION_OID);
  if (!ext) fail("credential certificate has no nonce extension");
  if (!equalBytes(extractNonce(new Uint8Array(ext.value)), nonce)) fail("nonce does not match");

  // 5. The key ID is the SHA-256 of the credential certificate's public key.
  let publicKey: Uint8Array;
  try {
    const key = await crypto.subtle.importKey(
      "spki",
      leaf.publicKey.rawData,
      { name: "ECDSA", namedCurve: "P-256" },
      true,
      ["verify"],
    );
    publicKey = new Uint8Array((await crypto.subtle.exportKey("raw", key)) as ArrayBuffer);
  } catch {
    fail("credential public key is not a P-256 key");
  }
  if (!equalBytes(await sha256(publicKey), keyIdBytes)) fail("public key does not match keyId");

  // 6–9. rpIdHash, counter, aaguid, credential ID.
  const ad = parseAuthData(authData);
  if (!(await rpIdMatches(ad.rpIdHash, input.appId))) fail("rpIdHash does not match the App ID");
  if (ad.counter !== 0) fail("counter is not 0");
  if (!ad.aaguid || !ad.credentialId) fail("authenticator data has no attested credential");
  let environment: AttestationResult["environment"];
  if (equalBytes(ad.aaguid, AAGUID_PRODUCTION)) environment = "production";
  else if (equalBytes(ad.aaguid, AAGUID_DEVELOPMENT)) {
    if (!input.allowDevelopment) fail("development App Attest keys are not accepted");
    environment = "development";
  } else fail("aaguid is not appattest");
  if (!equalBytes(ad.credentialId, keyIdBytes)) fail("credential ID does not match keyId");

  return {
    publicKey,
    environment,
    receipt: receiptRaw instanceof Uint8Array ? receiptRaw : null,
  };
}

/** Whether an rpIdHash is SHA-256 of one of the comma-separated App IDs. The iPhone app
 *  and its Watch app have different bundle IDs, so each signs with its own App ID. */
async function rpIdMatches(rpIdHash: Uint8Array, appIds: string): Promise<boolean> {
  for (const id of appIds.split(",").map((s) => s.trim()).filter(Boolean)) {
    if (equalBytes(rpIdHash, await sha256(id))) return true;
  }
  return false;
}

export interface AssertionInput {
  assertion: Uint8Array;
  /** The exact bytes the client hashed for clientDataHash (the canonical JSON body). */
  clientData: Uint8Array;
  publicKey: Uint8Array;
  previousCounter: number;
  appId: string;
}

/** Verifies an assertion and returns its counter, which the caller must store. */
export function verifyAssertion(input: AssertionInput): Promise<number> {
  return asAttestError(() => assertion(input));
}

async function assertion(input: AssertionInput): Promise<number> {
  let obj;
  try {
    obj = decodeCbor(input.assertion);
  } catch {
    fail("assertion is not valid CBOR");
  }
  const signature = asBytes(field(obj, "signature"), "signature");
  const authData = asBytes(field(obj, "authenticatorData"), "authenticatorData");

  const clientDataHash = await sha256(input.clientData);
  const nonce = await sha256(concat(authData, clientDataHash));

  let ok = false;
  try {
    const key = await crypto.subtle.importKey(
      "raw",
      input.publicKey,
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["verify"],
    );
    ok = await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      key,
      derSignatureToRaw(signature, 32),
      nonce,
    );
  } catch {
    ok = false;
  }
  if (!ok) fail("assertion signature does not verify");

  const ad = parseAuthData(authData);
  if (!(await rpIdMatches(ad.rpIdHash, input.appId))) fail("rpIdHash does not match the App ID");
  if (ad.counter <= input.previousCounter) fail("assertion counter did not increase");
  return ad.counter;
}
