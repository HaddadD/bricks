// Weeks start on Monday at 00:00 UTC and are named by that Monday's date.

const DAY_MS = 24 * 3600 * 1000;

/** "YYYY-MM-DD" of the Monday (UTC) starting the week that contains `ms`. */
export function weekOf(ms: number): string {
  const d = new Date(ms);
  const sinceMonday = (d.getUTCDay() + 6) % 7; // Monday 0 ... Sunday 6
  const monday = Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate()) - sinceMonday * DAY_MS;
  return new Date(monday).toISOString().slice(0, 10);
}

/** When the week named `week` ends (the next Monday 00:00 UTC), in ms. */
export function weekEnds(week: string): number {
  return Date.parse(`${week}T00:00:00Z`) + 7 * DAY_MS;
}

export function isWeekKey(s: string): boolean {
  return /^\d{4}-\d{2}-\d{2}$/.test(s) && weekOf(Date.parse(`${s}T00:00:00Z`)) === s;
}
