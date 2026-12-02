import { describe, expect, it } from "vitest";
import { derSignatureToRaw, fromBase64 } from "../src/bytes";
import { canonicalJson, CanonicalError, signedBytes } from "../src/canonical";
import { decodeCbor } from "../src/cbor";
import { checkShape, findBlocked, placeholderName, validateNickname, compile } from "../src/nickname";
import {
  implausible,
  MAX_POINTS_PER_MOVE,
  UNVERIFIED_DEFAULTS,
  VERIFIED_LIMITS,
  type GameStats,
} from "../src/plausibility";
import { isWeekKey, weekOf } from "../src/week";
import { encodeCbor } from "./cbor-encode";

describe("canonical JSON", () => {
  it("sorts keys, drops whitespace and the proof", () => {
    const body = { score: 10, proof: { kind: "x" }, appVersion: "1.8 (2)", a: [3, { z: 1, b: null }], ok: true };
    expect(new TextDecoder().decode(signedBytes(body))).toBe(
      '{"a":[3,{"b":null,"z":1}],"appVersion":"1.8 (2)","ok":true,"score":10}',
    );
  });

  it("writes non-ASCII and slashes raw, escapes quotes and controls", () => {
    expect(canonicalJson({ n: "砖块/Ünïcode", q: 'a"b\\c\n' })).toBe('{"n":"砖块/Ünïcode","q":"a\\"b\\\\c\\n"}');
  });

  it("refuses fractions", () => {
    expect(() => canonicalJson({ x: 1.5 })).toThrow(CanonicalError);
    expect(() => canonicalJson({ x: -0 })).toThrow(CanonicalError);
  });
});

describe("CBOR", () => {
  it("round-trips maps, arrays, bytes, text and ints", () => {
    const m = new Map<string, unknown>([
      ["a", 1],
      ["b", [new Uint8Array([1, 2]), "x", -5, 70000, true, null]],
    ]);
    const out = decodeCbor(encodeCbor(m)) as Map<string, unknown>;
    expect(out.get("a")).toBe(1);
    expect(out.get("b")).toEqual([new Uint8Array([1, 2]), "x", -5, 70000, true, null]);
  });

  it("rejects truncation, trailing bytes and indefinite lengths", () => {
    expect(() => decodeCbor(new Uint8Array([0x42, 1]))).toThrow();
    expect(() => decodeCbor(new Uint8Array([0x01, 0x02]))).toThrow(/trailing/);
    expect(() => decodeCbor(new Uint8Array([0x5f, 0xff]))).toThrow(/indefinite/);
  });
});

describe("DER signatures", () => {
  it("converts to raw r||s, padding and trimming", () => {
    const der = fromBase64("MEUCIQCAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAQIgAQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=");
    const raw = derSignatureToRaw(der, 32);
    expect(raw.length).toBe(64);
    expect(raw[0]).toBe(0x80);
    expect(raw[63]).toBe(0x20);
    const short = new Uint8Array([0x30, 0x06, 0x02, 0x01, 0x05, 0x02, 0x01, 0x07]);
    const r = derSignatureToRaw(short, 32);
    expect(r[31]).toBe(5);
    expect(r[63]).toBe(7);
  });
});

describe("weeks", () => {
  it("start on Monday 00:00 UTC", () => {
    expect(weekOf(Date.UTC(2026, 10, 30, 0, 0, 0))).toBe("2026-11-30"); // Monday
    expect(weekOf(Date.UTC(2026, 11, 6, 23, 59, 59))).toBe("2026-11-30"); // Sunday night
    expect(weekOf(Date.UTC(2026, 11, 7, 0, 0, 0))).toBe("2026-12-07"); // next Monday
    expect(weekOf(Date.UTC(2026, 11, 29, 12))).toBe("2026-12-28");
    expect(weekOf(Date.UTC(2027, 0, 3, 12))).toBe("2026-12-28"); // across the new year
  });

  it("validates week keys", () => {
    expect(isWeekKey("2026-11-30")).toBe(true);
    expect(isWeekKey("2026-12-01")).toBe(false); // a Tuesday
    expect(isWeekKey("30-11-2026")).toBe(false);
  });
});

describe("plausibility", () => {
  const NOW = Date.UTC(2026, 11, 2, 12);
  const game = (over: Partial<GameStats> = {}): GameStats => ({
    score: 1200,
    lines: 40,
    moves: 120,
    durationSeconds: 600,
    endedAtMs: NOW - 60_000,
    ...over,
  });
  const UNVERIFIED = { maxPointsPerMove: UNVERIFIED_DEFAULTS.maxPointsPerMove, minSecondsPerMove: UNVERIFIED_DEFAULTS.minSecondsPerMove };

  it("accepts an ordinary game", () => {
    expect(implausible(game(), VERIFIED_LIMITS, NOW)).toBeNull();
    expect(implausible(game(), UNVERIFIED, NOW)).toBeNull();
  });

  it("caps points per move at 36 (verified) and 24 (unverified)", () => {
    expect(MAX_POINTS_PER_MOVE).toBe(36);
    expect(implausible(game({ moves: 100, score: 3600, durationSeconds: 100 }), VERIFIED_LIMITS, NOW)).toBeNull();
    expect(implausible(game({ moves: 100, score: 3601, durationSeconds: 100 }), VERIFIED_LIMITS, NOW)).toMatch(/score too high/);
    expect(implausible(game({ moves: 100, score: 2400, durationSeconds: 100 }), UNVERIFIED, NOW)).toBeNull();
    expect(implausible(game({ moves: 100, score: 2401, durationSeconds: 100 }), UNVERIFIED, NOW)).toMatch(/score too high/);
  });

  it("rejects games played faster than a quarter second a move", () => {
    expect(implausible(game({ moves: 400, durationSeconds: 99 }), VERIFIED_LIMITS, NOW)).toBeNull(); // 100 s, rounded down
    expect(implausible(game({ moves: 400, durationSeconds: 98 }), VERIFIED_LIMITS, NOW)).toMatch(/too fast/);
    expect(implausible(game({ moves: 400, durationSeconds: 150 }), UNVERIFIED, NOW)).toMatch(/too fast/);
  });

  it("rejects lines that don't fit the moves", () => {
    expect(implausible(game({ moves: 10, lines: 60, score: 300, durationSeconds: 10 }), VERIFIED_LIMITS, NOW)).toBeNull();
    expect(implausible(game({ moves: 10, lines: 61, score: 300, durationSeconds: 10 }), VERIFIED_LIMITS, NOW)).toMatch(/lines/);
    expect(implausible(game({ lines: -1 }), VERIFIED_LIMITS, NOW)).toMatch(/lines/);
  });

  it("rejects future and week-old games", () => {
    expect(implausible(game({ endedAtMs: NOW + 60_000 }), VERIFIED_LIMITS, NOW)).toBeNull(); // clock skew
    expect(implausible(game({ endedAtMs: NOW + 3 * 60_000 }), VERIFIED_LIMITS, NOW)).toMatch(/future/);
    expect(implausible(game({ endedAtMs: NOW - 6.9 * 86400_000 }), VERIFIED_LIMITS, NOW)).toBeNull();
    expect(implausible(game({ endedAtMs: NOW - 7.1 * 86400_000 }), VERIFIED_LIMITS, NOW)).toMatch(/7 days/);
  });

  it("rejects nonsense", () => {
    expect(implausible(game({ moves: 0, score: 0 }), VERIFIED_LIMITS, NOW)).toMatch(/moves/);
    expect(implausible(game({ score: -5 }), VERIFIED_LIMITS, NOW)).toMatch(/negative/);
    expect(implausible(game({ durationSeconds: -1 }), VERIFIED_LIMITS, NOW)).toMatch(/duration/);
  });
});

describe("nicknames", () => {
  it("trims, NFKC-normalizes and collapses spaces", () => {
    expect(checkShape("  Ｂｒｉｃｋ   Ｍａｓｔｅｒ ")).toEqual({ ok: true, nickname: "Brick Master" });
  });

  it("takes letters in any script, digits, space, _ - .", () => {
    for (const n of ["Wilson", "砖块大师", "方塊高手", "Ólafur_99", "Дмитрий", "שחקן.1", "लड़का-7", "ผู้เล่น", "j.d-x_1"]) {
      expect(validateNickname(n), n).toMatchObject({ ok: true });
    }
  });

  it("refuses other characters", () => {
    for (const n of ["Bad!name", "emoji😀x", "tab\there", "a<b>c", "zero​width", "___", "..."]) {
      expect(validateNickname(n), n).toMatchObject({ ok: false, reason: "characters" });
    }
  });

  it("requires 3 to 16 characters", () => {
    expect(validateNickname("ab")).toMatchObject({ ok: false, reason: "length" });
    expect(validateNickname("abc")).toMatchObject({ ok: true });
    expect(validateNickname("a".repeat(16))).toMatchObject({ ok: true });
    expect(validateNickname("a".repeat(17))).toMatchObject({ ok: false, reason: "length" });
    expect(validateNickname("   ")).toMatchObject({ ok: false, reason: "length" });
    expect(validateNickname(42)).toMatchObject({ ok: false });
    // Graphemes, not code points: 16 Thai/Devanagari characters with marks are fine.
    expect(validateNickname("ผู้เล่น")).toMatchObject({ ok: true });
    expect(validateNickname("a" + "\u0301\u0300\u0302\u0303\u0304" + "bc")).toMatchObject({ ok: false, reason: "characters" });
  });

  it("blocks offensive words through case, leetspeak, separators and stretching", () => {
    for (const n of ["fuck", "FUCK", "F.u.c.k", "fuuuuck", "f_u_c_k_er", "Sh1tHead", "5hit", "B1TCH", "a$$" /* charset */, "biiitch99", "MotherFvcker"]) {
      const r = validateNickname(n);
      expect(r.ok, n).toBe(false);
    }
    expect(validateNickname("xXnIgGeRXx")).toMatchObject({ ok: false, reason: "blocked" });
    expect(validateNickname("fаggot")).toMatchObject({ ok: false, reason: "blocked" }); // Cyrillic а
  });

  it("blocks short words only as whole words", () => {
    for (const n of ["Ass", "Big Ass", "BigAss", "ass69", "a s s", "Cum Lord", "dick"]) {
      expect(validateNickname(n), n).toMatchObject({ ok: false, reason: "blocked" });
    }
    for (const n of ["Classy", "Assassin", "Glass Cannon", "Cucumber", "Pakistan Fan", "Dickens", "Cocktail", "As Good As"]) {
      expect(validateNickname(n), n).toMatchObject({ ok: true });
    }
  });

  it("blocks Chinese profanity in both scripts", () => {
    for (const n of ["操你妈", "傻逼玩家", "我是SB", "他媽的", "幹你娘", "草 泥 马", "王八蛋123", "支那人", "nmsl", "caonima"]) {
      expect(validateNickname(n), n).toMatchObject({ ok: false, reason: "blocked" });
    }
    for (const n of ["砖块大师", "方塊高手", "快乐玩家", "妈妈的猫"]) {
      expect(validateNickname(n), n).toMatchObject({ ok: true });
    }
  });

  it("reserves staff-sounding names", () => {
    expect(validateNickname("Admin")).toMatchObject({ ok: false, reason: "blocked" });
    expect(validateNickname("BRICKS Official")).toMatchObject({ ok: false, reason: "blocked" });
  });

  it("applies extra admin words", () => {
    const extra = compile([{ word: "badword", mode: "contains" }]);
    expect(findBlocked("my_b.a.d.w.o.r.d", extra)?.word).toBe("badword");
    expect(findBlocked("goodword", extra)).toBeNull();
  });

  it("makes valid placeholder names", () => {
    for (let i = 0; i < 20; i++) expect(validateNickname(placeholderName())).toMatchObject({ ok: true });
  });
});
