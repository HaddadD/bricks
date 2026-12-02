// A minimal CBOR (RFC 8949) decoder: enough for App Attest attestation and assertion
// objects. Definite lengths only (which is all Apple sends); maps decode to Map so that
// non-string keys survive.

export type CborValue =
  | number
  | bigint
  | string
  | boolean
  | null
  | undefined
  | Uint8Array
  | CborValue[]
  | Map<CborValue, CborValue>;

const MAX_DEPTH = 16;

export function decodeCbor(data: Uint8Array): CborValue {
  const r = new Reader(data);
  const v = r.item(0);
  if (r.pos !== data.length) throw new Error("CBOR: trailing bytes");
  return v;
}

class Reader {
  pos = 0;
  constructor(private readonly d: Uint8Array) {}

  private byte(): number {
    if (this.pos >= this.d.length) throw new Error("CBOR: unexpected end");
    return this.d[this.pos++]!;
  }

  private bytes(n: number): Uint8Array {
    if (n < 0 || this.pos + n > this.d.length) throw new Error("CBOR: unexpected end");
    const out = this.d.subarray(this.pos, this.pos + n);
    this.pos += n;
    return out;
  }

  private arg(info: number): number | bigint {
    if (info < 24) return info;
    if (info === 24) return this.byte();
    if (info === 25) return (this.byte() << 8) | this.byte();
    if (info === 26) {
      const b = this.bytes(4);
      return ((b[0]! << 24) >>> 0) + (b[1]! << 16) + (b[2]! << 8) + b[3]!;
    }
    if (info === 27) {
      const b = this.bytes(8);
      let v = 0n;
      for (const x of b) v = (v << 8n) | BigInt(x);
      return v <= BigInt(Number.MAX_SAFE_INTEGER) ? Number(v) : v;
    }
    throw new Error("CBOR: indefinite lengths are not supported");
  }

  private length(info: number): number {
    const n = this.arg(info);
    if (typeof n !== "number" || n > this.d.length) throw new Error("CBOR: length too large");
    return n;
  }

  item(depth: number): CborValue {
    if (depth > MAX_DEPTH) throw new Error("CBOR: nested too deeply");
    const initial = this.byte();
    const major = initial >> 5;
    const info = initial & 0x1f;
    switch (major) {
      case 0:
        return this.arg(info);
      case 1: {
        const n = this.arg(info);
        return typeof n === "number" ? -1 - n : -1n - n;
      }
      case 2:
        return this.bytes(this.length(info)).slice();
      case 3:
        return new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(this.bytes(this.length(info)));
      case 4: {
        const n = this.length(info);
        const out: CborValue[] = [];
        for (let i = 0; i < n; i++) out.push(this.item(depth + 1));
        return out;
      }
      case 5: {
        const n = this.length(info);
        const out = new Map<CborValue, CborValue>();
        for (let i = 0; i < n; i++) {
          const k = this.item(depth + 1);
          out.set(k, this.item(depth + 1));
        }
        return out;
      }
      case 6:
        // A tag: ignore it and return the tagged item.
        this.arg(info);
        return this.item(depth + 1);
      default: // 7
        if (info === 20) return false;
        if (info === 21) return true;
        if (info === 22) return null;
        if (info === 23) return undefined;
        throw new Error("CBOR: unsupported simple value or float");
    }
  }
}

/** Reads a string-keyed field from a decoded CBOR map. */
export function field(m: CborValue, key: string): CborValue {
  if (!(m instanceof Map)) throw new Error("CBOR: expected a map");
  return m.get(key);
}

export function asBytes(v: CborValue, what: string): Uint8Array {
  if (!(v instanceof Uint8Array)) throw new Error(`CBOR: ${what} is not a byte string`);
  return v;
}
