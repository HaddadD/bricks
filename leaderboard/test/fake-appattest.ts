// A synthetic App Attest: our own root and intermediate CA standing in for Apple's, and
// devices that attest and assert exactly as DCAppAttestService does.

import * as x509 from "@peculiar/x509";
import { concat, enc, sha256, toBase64 } from "../src/bytes";
import { NONCE_EXTENSION_OID } from "../src/appattest";
import { encodeCbor } from "./cbor-encode";

x509.cryptoProvider.set(crypto);

const DAY = 24 * 3600 * 1000;

export interface FakeCA {
  rootPem: string;
  root: x509.X509Certificate;
  inter: x509.X509Certificate;
  interKeys: CryptoKeyPair;
}

export async function makeCA(name = "Test App Attestation", now = Date.now()): Promise<FakeCA> {
  const alg = { name: "ECDSA", namedCurve: "P-384" } as const;
  const rootKeys = (await crypto.subtle.generateKey(alg, true, ["sign", "verify"])) as CryptoKeyPair;
  const root = await x509.X509CertificateGenerator.createSelfSigned({
    serialNumber: "01",
    name: `CN=${name} Root CA, O=Test`,
    notBefore: new Date(now - 365 * DAY),
    notAfter: new Date(now + 3650 * DAY),
    keys: rootKeys,
    signingAlgorithm: { name: "ECDSA", hash: "SHA-384" },
    extensions: [
      new x509.BasicConstraintsExtension(true, undefined, true),
      new x509.KeyUsagesExtension(x509.KeyUsageFlags.keyCertSign | x509.KeyUsageFlags.cRLSign, true),
    ],
  });
  const interKeys = (await crypto.subtle.generateKey(alg, true, ["sign", "verify"])) as CryptoKeyPair;
  const inter = await x509.X509CertificateGenerator.create({
    serialNumber: "02",
    subject: `CN=${name} CA 1, O=Test`,
    issuer: root.subject,
    notBefore: new Date(now - 300 * DAY),
    notAfter: new Date(now + 3000 * DAY),
    publicKey: interKeys.publicKey,
    signingKey: rootKeys.privateKey,
    signingAlgorithm: { name: "ECDSA", hash: "SHA-384" },
    extensions: [
      new x509.BasicConstraintsExtension(true, 0, true),
      new x509.KeyUsagesExtension(x509.KeyUsageFlags.keyCertSign | x509.KeyUsageFlags.cRLSign, true),
    ],
  });
  return { rootPem: root.toString("pem"), root, inter, interKeys };
}

function nonceExtension(nonce: Uint8Array): Uint8Array {
  // SEQUENCE { [1] { OCTET STRING nonce } }
  return concat(new Uint8Array([0x30, 0x24, 0xa1, 0x22, 0x04, 0x20]), nonce);
}

function counterBytes(n: number): Uint8Array {
  return new Uint8Array([(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255]);
}

/** Raw r||s to DER, as Apple returns signatures. */
function rawToDer(raw: Uint8Array): Uint8Array {
  const half = raw.length / 2;
  const int = (b: Uint8Array) => {
    let i = 0;
    while (i < b.length - 1 && b[i] === 0) i++;
    let v = b.subarray(i);
    if (v[0]! & 0x80) v = concat(new Uint8Array([0]), v);
    return concat(new Uint8Array([0x02, v.length]), v);
  };
  const body = concat(int(raw.subarray(0, half)), int(raw.subarray(half)));
  return concat(new Uint8Array([0x30, body.length]), body);
}

export interface AttestOptions {
  appId: string;
  challenge: string;
  aaguid?: "appattest" | "appattestdevelop" | string;
  counter?: number;
  /** Corrupt one thing, to check each rule is enforced. */
  tamper?: "nonce" | "keyId" | "credentialId" | "fmt";
  /** Certificate validity is centred on this time. */
  now?: number;
}

export class FakeDevice {
  counter = 0;
  private constructor(
    readonly keys: CryptoKeyPair,
    readonly keyId: string,
    readonly keyIdBytes: Uint8Array,
    readonly appId: string,
  ) {}

  static async create(appId: string): Promise<FakeDevice> {
    const keys = (await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, [
      "sign",
      "verify",
    ])) as CryptoKeyPair;
    const raw = new Uint8Array((await crypto.subtle.exportKey("raw", keys.publicKey)) as ArrayBuffer);
    const keyIdBytes = await sha256(raw);
    return new FakeDevice(keys, toBase64(keyIdBytes), keyIdBytes, appId);
  }

  /** attestKey(keyId, clientDataHash: SHA256(challenge)) → base64 attestation object. */
  async attest(ca: FakeCA, o: AttestOptions): Promise<string> {
    const aaguidName = o.aaguid ?? "appattest";
    const aaguid = new Uint8Array(16);
    aaguid.set(enc.encode(aaguidName).subarray(0, 16));
    const credId = o.tamper === "credentialId" ? new Uint8Array(32).fill(7) : this.keyIdBytes;
    const authData = concat(
      await sha256(o.appId),
      new Uint8Array([0x40]),
      counterBytes(o.counter ?? 0),
      aaguid,
      new Uint8Array([0, credId.length]),
      credId,
      new Uint8Array([0xa5, 0x01, 0x02]), // a stub COSE key; the server reads the certificate's
    );
    let nonce = await sha256(concat(authData, await sha256(o.challenge)));
    if (o.tamper === "nonce") nonce = await sha256("something else");

    let publicKey = this.keys.publicKey;
    if (o.tamper === "keyId") {
      const other = (await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, [
        "sign",
        "verify",
      ])) as CryptoKeyPair;
      publicKey = other.publicKey;
    }
    const now = o.now ?? Date.now();
    const leaf = await x509.X509CertificateGenerator.create({
      serialNumber: "0a",
      subject: "CN=device, OU=AAA Certification, O=Test",
      issuer: ca.inter.subject,
      notBefore: new Date(now - DAY),
      notAfter: new Date(now + 30 * DAY),
      publicKey,
      signingKey: ca.interKeys.privateKey,
      signingAlgorithm: { name: "ECDSA", hash: "SHA-256" },
      extensions: [new x509.Extension(NONCE_EXTENSION_OID, false, nonceExtension(nonce))],
    });
    const obj = new Map<string, unknown>([
      ["fmt", o.tamper === "fmt" ? "packed" : "apple-appattest"],
      [
        "attStmt",
        new Map<string, unknown>([
          ["x5c", [new Uint8Array(leaf.rawData), new Uint8Array(ca.inter.rawData)]],
          ["receipt", new Uint8Array([1, 2, 3])],
        ]),
      ],
      ["authData", authData],
    ]);
    return toBase64(encodeCbor(obj));
  }

  /** generateAssertion(keyId, clientDataHash: SHA256(clientData)) → base64 assertion. */
  async assert(clientData: Uint8Array, opts: { counter?: number; appId?: string } = {}): Promise<string> {
    const counter = opts.counter ?? ++this.counter;
    const authData = concat(await sha256(opts.appId ?? this.appId), new Uint8Array([0x00]), counterBytes(counter));
    const nonce = await sha256(concat(authData, await sha256(clientData)));
    const sig = new Uint8Array(
      await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, this.keys.privateKey, nonce),
    );
    const obj = new Map<string, unknown>([
      ["signature", rawToDer(sig)],
      ["authenticatorData", authData],
    ]);
    return toBase64(encodeCbor(obj));
  }
}
