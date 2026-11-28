const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** "12 min", "5 h", "3 d": a span in the largest whole unit that is at least 1, up to two days in hours. */
export function span(ms: number): string {
  if (ms < 2 * DAY) { return ms < HOUR ? `${Math.max(1, Math.floor(ms / MINUTE))} min` : `${Math.floor(ms / HOUR)} h`; }
  return `${Math.floor(ms / DAY)} d`;
}

/**
 * How long ago an instant was: "Just now" under a minute, otherwise "12 min ago". The screens that say it (rule sources,
 * academic sources) carry the absolute time in the element's title.
 */
export function ago(at: string, now: number): string {
  const ms = now - Date.parse(at);
  return ms < MINUTE ? 'Just now' : `${span(ms)} ago`;
}
