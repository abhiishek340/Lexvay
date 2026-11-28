/**
 * A request whose result a screen waits for by reading its list again (UX-1's Check now, UX-2's Sync now): the record, the
 * marker it showed when the request was made (the time of its latest check or attempt), and when to stop waiting. The
 * result is in once the marker moves; a record that has gone is done too.
 */
export interface Pending { readonly id: string; readonly since: string | null; readonly until: number }

/** A screen polls its list this often while a request is pending, and gives up after the timeout. */
export const POLL_MS = 2_000;
export const POLL_TIMEOUT_MS = 60_000;

export function pendingFrom(id: string, since: string | null, now: number): Pending {
  return { id, since, until: now + POLL_TIMEOUT_MS };
}

/** Whether the record shows a marker other than the one the request started from. */
export function recorded<T extends { readonly id: string }>(pending: Pick<Pending, 'id' | 'since'>, items: readonly T[],
  marker: (item: T) => string | null): boolean {
  const item = items.find((i) => i.id === pending.id);
  return !item || marker(item) !== pending.since;
}

/**
 * One poll's answer: the requests now recorded are finished, those past their deadline have timed out (the row then says
 * it is still waiting), and the rest keep the poller running.
 */
export function settle<T extends { readonly id: string }>(pending: readonly Pending[], items: readonly T[], marker: (item: T) => string | null,
  now: number): { waiting: Pending[]; finished: Pending[]; timedOut: Pending[] } {
  const waiting: Pending[] = [];
  const finished: Pending[] = [];
  const timedOut: Pending[] = [];
  for (const p of pending) {
    if (recorded(p, items, marker)) { finished.push(p); } else if (now >= p.until) { timedOut.push(p); } else { waiting.push(p); }
  }
  return { waiting, finished, timedOut };
}
