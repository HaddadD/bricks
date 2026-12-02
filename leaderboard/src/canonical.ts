// Canonical JSON: the exact bytes a client hashes before asking App Attest or Play
// Integrity to vouch for a request. The server rebuilds them from the parsed body, so the
// client must produce exactly the same thing:
//
//   - the request body minus its "proof" member;
//   - object keys sorted by Unicode code point (all keys are ASCII, so byte order);
//   - no whitespace anywhere;
//   - strings as JSON.stringify writes them: only ", \ and U+0000–U+001F escaped
//     (\b \f \n \r \t, else \u00xx in lowercase hex); "/" and non-ASCII are written as
//     raw UTF-8;
//   - numbers must be integers (no fractions, exponents or -0) in plain decimal;
//   - true, false and null as literals; arrays keep their order.
//
// Swift: JSONEncoder with outputFormatting [.sortedKeys, .withoutEscapingSlashes] writes
// this for the bodies this API takes. Kotlin: build a sorted map and serialize compactly.

export class CanonicalError extends Error {}

export function canonicalJson(value: unknown): string {
  if (value === null) return "null";
  switch (typeof value) {
    case "boolean":
      return value ? "true" : "false";
    case "number":
      if (!Number.isSafeInteger(value) || Object.is(value, -0)) {
        throw new CanonicalError("only integers are allowed in a signed body");
      }
      return String(value);
    case "string":
      return JSON.stringify(value);
    case "object": {
      if (Array.isArray(value)) return `[${value.map(canonicalJson).join(",")}]`;
      const obj = value as Record<string, unknown>;
      const keys = Object.keys(obj).sort(compareCodePoints);
      return `{${keys.map((k) => `${JSON.stringify(k)}:${canonicalJson(obj[k])}`).join(",")}}`;
    }
    default:
      throw new CanonicalError(`unsupported value of type ${typeof value}`);
  }
}

function compareCodePoints(a: string, b: string): number {
  const x = Array.from(a);
  const y = Array.from(b);
  for (let i = 0; i < Math.min(x.length, y.length); i++) {
    const d = x[i]!.codePointAt(0)! - y[i]!.codePointAt(0)!;
    if (d !== 0) return d;
  }
  return x.length - y.length;
}

/** The body minus its proof, canonicalized, as UTF-8 bytes. */
export function signedBytes(body: Record<string, unknown>): Uint8Array {
  const { proof: _proof, ...rest } = body;
  return new TextEncoder().encode(canonicalJson(rest));
}
