// Server-side plausibility limits. Every bound on a submitted game lives here.
//
// ---------------------------------------------------------------------------------------
// How many points can one move earn? (BRICKS/GameModel.swift, BRICKS/PowerUp.swift,
// BRICKS/Piece.swift as of 1.7.)
//
// Scoring:
//   - place(): +cellCount of the piece. The biggest piece is the 3x3 square: 9.
//   - resolveClears(): +award, where cleared = distinct cells in the completed rows and
//     columns and award = cleared, or round(cleared * 1.5) when more than one line went.
//   - awardGift(): +100 for a gift collected while every power-up is at its cap of 5
//     (otherwise a gift gives a power-up, not points).
//   - Nothing else adds points. Hammer and bomb remove bricks for nothing; shuffle and
//     rotate change the tray; undo restores the earlier score along with the board.
//
// Best single move: a line can only complete on a move that put a brick in it, so a
// piece whose footprint spans r rows and c columns completes at most r rows + c columns.
// Cleared cells = 10r + 10c - rc. Over the 19 shapes the maximum is the five-bar
// (r=1, c=5 or the reverse): 10 + 50 - 5 = 55 cells, award round(82.5) = 83, plus the 5
// placed: 88 points (the 3x3 square manages 9 + round(51 * 1.5) = 86). Gifts in those
// lines can add 100 each on top.
//
// That per-move peak cannot be repeated, though. Every cleared cell was first placed by a
// move, and the board starts empty, so over a game
//     cells cleared <= cells placed <= 9 * moves
// and the score is at most
//     placed + 1.5 * cleared + 0.5 per clearing move (rounding) + 100 * gifts
//   <= 9m + 13.5m + 0.5m + 100g = 23m + 100g.
// A gift spawns only when the score passes a threshold that then moves on by at least 280
// (giftThreshold = score + 280...320), so g <= S / 280 and
//     S <= 23m + 100 * S / 280   =>   S <= 23m * 280 / 180 = 35.8m.
// Undo doesn't change this: it rewinds score, board and gift threshold together, so the
// finished game is always a history of real moves - provided `moves` counts every
// placement, including undone ones (which only raises the bound).
//
// So MAX_POINTS_PER_MOVE = 36 holds for every honest game of any length, whatever the luck.
// Real games average about 9-12 points a move (3.9 cells a piece, ~1.2x for clears).
//
// Lines: one move completes at most 6 lines (r + c <= 6 for every shape).
// ---------------------------------------------------------------------------------------

export const MAX_POINTS_PER_MOVE = 36;
export const MAX_POINTS_SINGLE_MOVE = 88; // documentation: the per-move peak, before gifts
export const MAX_LINES_PER_MOVE = 6;
/** Verified games: a move takes at least this long (a drag and drop is never instant). */
export const MIN_SECONDS_PER_MOVE = 0.25;
/** Submissions may arrive late (offline play) but not after this. */
export const MAX_AGE_MS = 7 * 24 * 3600 * 1000;
/** Clock skew allowed for endedAt in the future. */
export const MAX_FUTURE_MS = 2 * 60 * 1000;
/** No one plays a single game for more than 30 days of active time. */
export const MAX_DURATION_SECONDS = 30 * 24 * 3600;
export const MAX_MOVES = 1_000_000;

/**
 * Unverified games (no App Attest / Play Integrity) get stricter limits. These defaults
 * can be overridden with env vars without an app update.
 */
export const UNVERIFIED_DEFAULTS = {
  /** Sustained points a move. Without gift bonuses the hard bound is 23. */
  maxPointsPerMove: 24,
  minSecondsPerMove: 0.5,
  /** Seconds between submissions from one player (verified: 5). */
  submitIntervalSeconds: 30,
};

export const VERIFIED_SUBMIT_INTERVAL_SECONDS = 5;

export interface GameStats {
  score: number;
  lines: number;
  moves: number;
  durationSeconds: number;
  endedAtMs: number;
}

export interface Limits {
  maxPointsPerMove: number;
  minSecondsPerMove: number;
}

export const VERIFIED_LIMITS: Limits = {
  maxPointsPerMove: MAX_POINTS_PER_MOVE,
  minSecondsPerMove: MIN_SECONDS_PER_MOVE,
};

/** Returns null when the game is plausible, else a short reason. */
export function implausible(g: GameStats, limits: Limits, nowMs: number): string | null {
  if (g.moves < 1 || g.moves > MAX_MOVES) return "moves out of range";
  // No lower bounds on score: `moves` and `lines` include undone ones, so an honest game
  // can score less than they suggest, and nobody cheats downwards.
  if (g.score < 0) return "negative score";
  if (g.score > g.moves * limits.maxPointsPerMove) return "score too high for the number of moves";
  if (g.lines < 0 || g.lines > g.moves * MAX_LINES_PER_MOVE) return "lines do not fit the moves";
  if (g.durationSeconds < 0 || g.durationSeconds > MAX_DURATION_SECONDS) return "duration out of range";
  // durationSeconds is whole seconds and may be rounded down: allow one second.
  if (g.durationSeconds + 1 < g.moves * limits.minSecondsPerMove) return "moves too fast";
  if (g.endedAtMs > nowMs + MAX_FUTURE_MS) return "endedAt is in the future";
  if (g.endedAtMs < nowMs - MAX_AGE_MS) return "endedAt is more than 7 days ago";
  return null;
}
