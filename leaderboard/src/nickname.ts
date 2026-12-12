// Nickname rules and the offensive-word filter.

import { BUILTIN_BLOCKLIST, type BlockMode } from "./blocklist";

export const MIN_LENGTH = 3;
export const MAX_LENGTH = 16;
/** Cap on code points, so combining marks can't pile up ("Zalgo" text). */
const MAX_CODE_POINTS = 48;
const MAX_MARKS_PER_CHARACTER = 3;

// Letters in any script (with their combining marks), decimal digits, space, _ - .
const ALLOWED = /^[\p{L}\p{M}\p{Nd} _.\-]+$/u;

export type NicknameResult =
  | { ok: true; nickname: string }
  | { ok: false; reason: "length" | "characters" | "blocked" };

const segmenter = new Intl.Segmenter(undefined, { granularity: "grapheme" });

/** Trim, NFKC-normalize and collapse runs of spaces. */
export function cleanNickname(raw: string): string {
  return raw.normalize("NFKC").trim().replace(/ {2,}/g, " ");
}

/** Checks shape only (length and characters), not the blocklist. */
export function checkShape(raw: unknown): NicknameResult {
  if (typeof raw !== "string") return { ok: false, reason: "characters" };
  const nickname = cleanNickname(raw);
  if (nickname.length > 0 && !ALLOWED.test(nickname)) return { ok: false, reason: "characters" };
  if (!/[\p{L}\p{Nd}]/u.test(nickname)) {
    return { ok: false, reason: nickname.length === 0 ? "length" : "characters" };
  }
  const graphemes = Array.from(segmenter.segment(nickname), (s) => s.segment);
  if (graphemes.length < MIN_LENGTH || graphemes.length > MAX_LENGTH) return { ok: false, reason: "length" };
  if (Array.from(nickname).length > MAX_CODE_POINTS) return { ok: false, reason: "length" };
  for (const g of graphemes) {
    if ((g.match(/\p{M}/gu)?.length ?? 0) > MAX_MARKS_PER_CHARACTER) return { ok: false, reason: "characters" };
  }
  return { ok: true, nickname };
}

// --- Filter --------------------------------------------------------------------------

const LEET: Record<string, string> = {
  "0": "o", "1": "i", "2": "z", "3": "e", "4": "a", "5": "s", "6": "g", "7": "t", "8": "b", "9": "g",
};

// Cyrillic and other look-alikes of Latin letters.
const HOMOGLYPHS: Record<string, string> = {
  "а": "a", "в": "b", "е": "e", "ё": "e", "к": "k", "м": "m", "н": "h", "о": "o", "р": "p",
  "с": "c", "т": "t", "у": "y", "х": "x", "і": "i", "ї": "i", "ј": "j", "ѕ": "s", "ԁ": "d",
  "ӏ": "l", "ı": "i", "ο": "o", "α": "a", "ν": "v", "κ": "k", "τ": "t", "ρ": "p",
};

const SEPARATORS = /[\s_.\-]+/gu;

/** Lowercase, strip accents and map look-alikes. Keeps separators and digits. */
function fold(s: string): string {
  const base = s.normalize("NFKC").toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").normalize("NFC");
  return Array.from(base, (ch) => HOMOGLYPHS[ch] ?? ch).join("");
}

/** The spellings of a folded string to test: digits as leetspeak (1 read as i and as l),
 *  and digits dropped. */
function variants(folded: string): string[] {
  const out = new Set<string>([folded]);
  if (/\d/.test(folded)) {
    out.add(folded.replace(/\d/g, (d) => LEET[d]!));
    out.add(folded.replace(/1/g, "l").replace(/\d/g, (d) => LEET[d]!));
    out.add(folded.replace(/\d/g, ""));
  }
  return [...out];
}

function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

/**
 * A pattern matching the word with every letter stretchable: "ass" -> /a+s{2,}/, so
 * "aaassss" matches but "as" doesn't.
 */
function wordPattern(word: string): string {
  const chars = Array.from(fold(word).replace(SEPARATORS, ""));
  let out = "";
  for (let i = 0; i < chars.length; ) {
    let j = i;
    while (j < chars.length && chars[j] === chars[i]) j++;
    const c = escapeRegExp(chars[i]!);
    out += j - i === 1 ? `${c}+` : `${c}{${j - i},}`;
    i = j;
  }
  return out;
}

export interface Matcher {
  word: string;
  mode: BlockMode;
  re: RegExp;
}

export function compile(entries: Array<{ word: string; mode: BlockMode }>): Matcher[] {
  return entries
    .filter((e) => fold(e.word).replace(SEPARATORS, "").length > 0)
    .map((e) => {
      const p = wordPattern(e.word);
      return { ...e, re: new RegExp(e.mode === "token" ? `^${p}$` : p, "u") };
    });
}

const BUILTIN = compile(BUILTIN_BLOCKLIST);

/** Splits camelCase and script changes as well as separators:
 *  "BigAss_99" -> ["Big", "Ass", "99"], "我是SB" -> ["我是", "SB"]. */
function tokens(nickname: string): string[] {
  return nickname
    .replace(/(\p{Ll})(\p{Lu})/gu, "$1 $2")
    .replace(/(\p{Script=Han})(?=[\p{Script=Latin}\d])/gu, "$1 ")
    .replace(/([\p{Script=Latin}\d])(?=\p{Script=Han})/gu, "$1 ")
    .split(SEPARATORS)
    .filter(Boolean);
}

/** The blocklist entry the nickname trips, or null. */
export function findBlocked(nickname: string, extra: Matcher[] = []): Matcher | null {
  const matchers = extra.length ? [...BUILTIN, ...extra] : BUILTIN;
  const squashed = variants(fold(nickname).replace(SEPARATORS, ""));
  const toks = tokens(nickname).flatMap((t) => variants(fold(t)));
  for (const m of matchers) {
    if (m.mode === "contains") {
      if (squashed.some((s) => m.re.test(s))) return m;
    } else if (squashed.some((s) => m.re.test(s)) || toks.some((t) => m.re.test(t))) {
      return m;
    }
  }
  return null;
}

export function validateNickname(raw: unknown, extra: Matcher[] = []): NicknameResult {
  const shape = checkShape(raw);
  if (!shape.ok) return shape;
  if (findBlocked(shape.nickname, extra)) return { ok: false, reason: "blocked" };
  return shape;
}

/** A neutral name for a player whose name was taken away. */
export function placeholderName(): string {
  return playerNumber(crypto.getRandomValues(new Uint16Array(1))[0]!);
}

/** "Player 1234" for n, stepping past the few numbers the blocklist reads as words
 *  (4455, 8008, ...), so a stand-in name is always one the board accepts. */
function playerNumber(n: number): string {
  for (let i = 0; i < 10000; i++) {
    const name = `Player ${String((n + i) % 10000).padStart(4, "0")}`;
    if (!findBlocked(name)) return name;
  }
  return "Player";
}

/**
 * A Game Center alias or Play Games gamer name, made into a board name: characters the
 * board doesn't take are dropped and it's cut to 16. If what's left is too short or
 * blocked, the player gets a "Player 1234" that stays the same for their account (the
 * seed), so it doesn't change at every sign-in.
 */
export async function nicknameFromAccount(raw: unknown, seed: string, extra: Matcher[] = []): Promise<string> {
  if (typeof raw === "string") {
    const kept = Array.from(raw.normalize("NFKC"))
      .filter((ch) => /[\p{L}\p{M}\p{Nd} _.\-]/u.test(ch))
      .join("");
    const cleaned = cleanNickname(kept);
    const cut = Array.from(segmenter.segment(cleaned), (s) => s.segment)
      .slice(0, MAX_LENGTH)
      .join("")
      .trim();
    const r = validateNickname(cut, extra);
    if (r.ok) return r.nickname;
  }
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(seed)));
  return playerNumber((digest[0]! << 8) | digest[1]!);
}
