import { AccessStatus, AuthorityClass, CheckOutcome, Role, RuleSourceView, SourceHealth } from '../../../core/models';
import { stateOrder } from '../../../core/rules';
import { MarkTone, Status } from '../../../ui/status-mark';

/**
 * A source's health as a mark and a word (UX-1). The tones are found, missing and quiet (an ink-3 mark beside an ink-2
 * word): health is about the monitoring, never about the law, so nothing here borrows a finding's meaning beyond its
 * colour. The shapes keep the states apart without the colour: a disc for current, a dashed ring for stale or not read yet, a filled
 * square for failing, an outline square for blocked, a half disc for content that may not be the rule text, an
 * outline ring for not reviewed.
 */
const HEALTH: Record<SourceHealth, { readonly mark: Status; readonly tone: MarkTone; readonly word: string }> = {
  HEALTHY: { mark: 'EVIDENCE_FOUND', tone: 'found', word: 'Current' },
  STALE: { mark: 'OUTDATED', tone: 'quiet', word: 'Stale' },
  FAILING: { mark: 'EVIDENCE_MISSING', tone: 'missing', word: 'Failing' },
  BLOCKED: { mark: 'BLOCKED', tone: 'missing', word: 'Blocked' },
  SUSPECT: { mark: 'AMBIGUOUS', tone: 'missing', word: 'Suspect content' },
  UNREVIEWED: { mark: 'NOT_REVIEWED', tone: 'quiet', word: 'Not reviewed' },
};

export interface HealthView { readonly mark: Status; readonly tone: MarkTone; readonly label: string }

/**
 * "Failing, 4 in a row" says how many checks in a row could not fetch the source. A stale source that no check has ever
 * read says "Not read yet": it is not out of date, there is nothing to be out of date.
 */
export function healthView(source: Pick<RuleSourceView, 'health' | 'consecutiveFailures' | 'lastSuccessAt'>): HealthView {
  const h = HEALTH[source.health];
  if (source.health === 'STALE' && !source.lastSuccessAt) { return { mark: h.mark, tone: h.tone, label: 'Not read yet' }; }
  return { mark: h.mark, tone: h.tone, label: source.health === 'FAILING' ? `${h.word}, ${source.consecutiveFailures} in a row` : h.word };
}

/**
 * What a check found, in words. `link` is the part that opens the rule version the check made or waits behind; the
 * words read whole without it ("Changed, draft created").
 */
export interface OutcomeWords { readonly before: string; readonly link: string | null; readonly after: string }

export function outcomeWords(outcome: CheckOutcome, detail: string | null): OutcomeWords {
  const plain = (before: string): OutcomeWords => ({ before, link: null, after: '' });
  switch (outcome) {
    case 'UNCHANGED': return plain('No change');
    case 'NOT_MODIFIED': return plain('Not modified');
    case 'CHANGED': return { before: 'Changed, ', link: 'draft created', after: '' };
    case 'CHANGED_QUEUED': return { before: 'Changed, kept behind ', link: 'the waiting draft', after: '' };
    case 'DRAFT_EXISTS': return plain('Changed while a draft waited, not kept');
    case 'SUSPECT_CONTENT': return plain(detail ? `Suspect content (${detail})` : 'Suspect content');
    case 'BLOCKED_BY_ROBOTS': return plain('Blocked by robots.txt');
    case 'FETCH_FAILED': return plain('Could not fetch');
  }
}

export function outcomeSentence(words: OutcomeWords): string {
  return `${words.before}${words.link ?? ''}${words.after}`;
}

export const AUTHORITY_LABEL: Record<AuthorityClass, string> = {
  STATUTE: 'Statute',
  ADMIN_RULE: 'Administrative rule',
  REGISTER: 'Register',
  BOARD_GUIDANCE: 'Board guidance',
  BOARD_FORM: 'Board form',
  OTHER: 'Other',
};

export const ACCESS_LABEL: Record<AccessStatus, string> = {
  UNREVIEWED: 'Not reviewed',
  PERMITTED: 'Permitted',
  RESTRICTED: 'Restricted',
  BLOCKED: 'Blocked',
};

/** The intervals a person chooses from; the server takes any number of hours from 1 to 720. */
export const INTERVALS: readonly { readonly hours: number; readonly label: string }[] = [
  { hours: 24, label: 'Daily' }, { hours: 168, label: 'Weekly' }, { hours: 720, label: 'Monthly' },
];

export function intervalLabel(hours: number): string {
  return INTERVALS.find((i) => i.hours === hours)?.label ?? `Every ${hours} h`;
}

/** The host of a source's address, lower case and without a port, as the governance's allowed hosts name it. */
export function hostOf(url: string): string {
  try {
    return new URL(url).hostname;
  } catch {
    return '';
  }
}

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** "Just now", "12 min", "5 h", "3 d": a span in the largest whole unit that is at least 1, up to two days in hours. */
function span(ms: number): string {
  if (ms < 2 * DAY) { return ms < HOUR ? `${Math.max(1, Math.floor(ms / MINUTE))} min` : `${Math.floor(ms / HOUR)} h`; }
  return `${Math.floor(ms / DAY)} d`;
}

/** The last check as relative time; the absolute time travels in the cell's title. */
export function lastCheckText(lastCheckedAt: string | null, now: number): string {
  if (!lastCheckedAt) { return 'Not checked yet'; }
  const ago = now - Date.parse(lastCheckedAt);
  return ago < MINUTE ? 'Just now' : `${span(ago)} ago`;
}

/**
 * When the scheduler reads the source next. A paused source is not read; one whose access is not PERMITTED is read
 * only when a person asks, so it has no next check at all.
 */
export function nextCheckText(source: Pick<RuleSourceView, 'active' | 'nextCheckAt' | 'governance'>, now: number): string {
  if (!source.active) { return 'Paused'; }
  if (source.governance.accessStatus !== 'PERMITTED' || !source.nextCheckAt) { return 'Not scheduled'; }
  const due = Date.parse(source.nextCheckAt) - now;
  return due <= 0 ? 'Due now' : `Next in ${span(due)}`;
}

export interface SourceGroup { readonly code: string; readonly name: string; readonly rows: readonly RuleSourceView[] }

/** Active sources first, then paused ones; by label within each. */
function bySchedule(a: RuleSourceView, b: RuleSourceView): number {
  return Number(b.active) - Number(a.active) || a.label.localeCompare(b.label);
}

/** The sources by state, in the order of the workspace's state tabs; a state without sources has no group. */
export function groupSources(sources: readonly RuleSourceView[], targets: readonly string[], name: (code: string) => string): SourceGroup[] {
  return stateOrder(sources.map((s) => s.jurisdiction), targets).map((code) => ({
    code,
    name: name(code),
    rows: sources.filter((s) => s.jurisdiction === code).sort(bySchedule),
  }));
}

/** The state tabs: every target state, so each can say it has no source yet, then any other state that has one. */
export function sourceStates(sources: readonly RuleSourceView[], targets: readonly string[]): string[] {
  return stateOrder([...targets, ...sources.map((s) => s.jurisdiction)], targets);
}

/** What a role may do with sources; each control is hidden, not disabled, for a role without the permission. */
export interface SourceActions { readonly add: boolean; readonly check: boolean; readonly pause: boolean; readonly governance: boolean }

export function sourceActions(role: Role | null): SourceActions {
  const admin = role === 'ADMIN';
  const reviewer = admin || role === 'REVIEWER';
  return { add: reviewer, check: reviewer, pause: admin, governance: admin };
}

/** Check now is never offered for a source whose access forbids every request. */
export function checkOffered(access: AccessStatus): boolean {
  return access !== 'RESTRICTED' && access !== 'BLOCKED';
}

/** The screen polls the list this often while a requested check has not been recorded, and gives up after the timeout. */
export const POLL_MS = 2_000;
export const POLL_TIMEOUT_MS = 60_000;

/** A requested check: the source, the time of its latest check when it was asked for, and when to stop waiting. */
export interface PendingCheck { readonly id: string; readonly since: string | null; readonly until: number }

export function pendingCheck(source: Pick<RuleSourceView, 'id' | 'latestCheck'>, now: number): PendingCheck {
  return { id: source.id, since: source.latestCheck?.checkedAt ?? null, until: now + POLL_TIMEOUT_MS };
}

/** Whether a source shows a check newer than the one a pending check started from (a source that is gone is done too). */
export function checkRecorded(pending: Pick<PendingCheck, 'id' | 'since'>, sources: readonly RuleSourceView[]): boolean {
  const source = sources.find((s) => s.id === pending.id);
  return !source || (source.latestCheck?.checkedAt ?? null) !== pending.since;
}

/**
 * One poll's answer: the checks now recorded are finished, those past their deadline have timed out (the row then says
 * "Still checking"), and the rest keep the poller running.
 */
export function settleChecks(pending: readonly PendingCheck[], sources: readonly RuleSourceView[], now: number):
  { waiting: PendingCheck[]; finished: PendingCheck[]; timedOut: PendingCheck[] } {
  const waiting: PendingCheck[] = [];
  const finished: PendingCheck[] = [];
  const timedOut: PendingCheck[] = [];
  for (const p of pending) {
    if (checkRecorded(p, sources)) { finished.push(p); } else if (now >= p.until) { timedOut.push(p); } else { waiting.push(p); }
  }
  return { waiting, finished, timedOut };
}
