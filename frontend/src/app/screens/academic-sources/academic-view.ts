import { AcademicSourceKind, AcademicSourceView, AcademicSync, AcademicSyncCounts, Role } from '../../core/models';
import { span } from '../../ui/relative-time';
import { MarkTone, Status } from '../../ui/status-mark';

const MINUTE = 60_000;

/**
 * How well an academic source keeps Lexvay's programs current, named as the backend would name it: AC-2 exposes the facts
 * and no health, so this is the only place it is computed until AC-2c moves `academicSourceHealth` to the server as
 * `AcademicSourceHealth.of` (D-672).
 */
export type AcademicSourceHealth = 'NOT_SYNCED' | 'CURRENT' | 'STALE' | 'FAILING';

/**
 * The rule (D-672, after FIX-11): a sync that failed for good, and every one after it until a sync succeeds, makes the
 * source FAILING. A source never read successfully is NOT_SYNCED; it is never CURRENT for having existed. One read
 * successfully within twice its schedule is CURRENT, otherwise STALE. Pausing changes nothing here: a paused source's
 * last export ages like any other, and the schedule column already says it is paused.
 */
export function academicSourceHealth(source: Pick<AcademicSourceView, 'health' | 'scheduleMinutes'>, now: number): AcademicSourceHealth {
  const { consecutiveFailures, lastSuccessAt } = source.health;
  if (consecutiveFailures > 0) { return 'FAILING'; }
  if (!lastSuccessAt) { return 'NOT_SYNCED'; }
  return Date.parse(lastSuccessAt) + 2 * source.scheduleMinutes * MINUTE < now ? 'STALE' : 'CURRENT';
}

/**
 * The health as a mark and a word, in FIX-11's words and marks: current is found, failing is missing, and the two that
 * only say nothing has arrived lately take the rule sources' quiet dashed ring (an ink-3 mark beside an ink-2 word), so
 * "never read" and "stale" look the same on both sources screens and the word tells them apart. Health is about the
 * export arriving, never about the programs or the law.
 */
const HEALTH: Record<AcademicSourceHealth, { readonly mark: Status; readonly tone: MarkTone; readonly word: string }> = {
  NOT_SYNCED: { mark: 'OUTDATED', tone: 'quiet', word: 'Not synced yet' },
  CURRENT: { mark: 'EVIDENCE_FOUND', tone: 'found', word: 'Current' },
  STALE: { mark: 'OUTDATED', tone: 'quiet', word: 'Stale' },
  FAILING: { mark: 'EVIDENCE_MISSING', tone: 'missing', word: 'Failing' },
};

export interface HealthView { readonly health: AcademicSourceHealth; readonly mark: Status; readonly tone: MarkTone; readonly label: string }

/** "Failing, 2 in a row" says how many syncs in a row failed. */
export function healthView(source: Pick<AcademicSourceView, 'health' | 'scheduleMinutes'>, now: number): HealthView {
  const health = academicSourceHealth(source, now);
  const h = HEALTH[health];
  return { health, mark: h.mark, tone: h.tone, label: health === 'FAILING' ? `${h.word}, ${source.health.consecutiveFailures} in a row` : h.word };
}

export const KIND_LABEL: Record<AcademicSourceKind, string> = { DROP_FOLDER: 'Drop folder', SFTP: 'SFTP' };

/** An SFTP source's server as the row shows it: the host, and the port only when it is not SSH's own. */
export function sftpAddress(connection: Pick<AcademicSourceView['connection'], 'host' | 'port'>): string {
  return connection.port && connection.port !== 22 ? `${connection.host}:${connection.port}` : (connection.host ?? '');
}

/** The schedules a person chooses from; the server takes any number of minutes from 15 to 10 080 (a week). */
export const SCHEDULES: readonly { readonly minutes: number; readonly label: string }[] = [
  { minutes: 60, label: 'Hourly' }, { minutes: 360, label: 'Every 6 h' }, { minutes: 1440, label: 'Daily' }, { minutes: 10_080, label: 'Weekly' },
];

export function scheduleLabel(minutes: number): string {
  const named = SCHEDULES.find((s) => s.minutes === minutes)?.label;
  if (named) { return named; }
  if (minutes % 1440 === 0) { return `Every ${minutes / 1440} d`; }
  return minutes % 60 === 0 ? `Every ${minutes / 60} h` : `Every ${minutes} min`;
}

/** The schedule column: how often the source runs, or that it does not. */
export function scheduleText(source: Pick<AcademicSourceView, 'active' | 'scheduleMinutes'>): string {
  return source.active ? scheduleLabel(source.scheduleMinutes) : 'Paused';
}

/** When the scheduler runs the source next; a paused source is not run until a person asks. */
export function nextSyncText(source: Pick<AcademicSourceView, 'active' | 'nextSyncAt'>, now: number): string {
  if (!source.active) { return 'Not while paused'; }
  if (!source.nextSyncAt) { return 'Not scheduled'; }
  const due = Date.parse(source.nextSyncAt) - now;
  return due <= 0 ? 'Due now' : `In ${span(due)}`;
}

const plural = (n: number, one: string, many = `${one}s`): string => `${n} ${n === 1 ? one : many}`;

function joined(parts: readonly string[]): string {
  return parts.length < 2 ? (parts[0] ?? '') : `${parts.slice(0, -1).join(', ')} and ${parts.at(-1)}`;
}

/**
 * What an applied export did, as the history says it: "1 program, 3 courses, 2 groups and 1 document created", then how
 * many records it left as they were, how many it withdrew, and, only when there were any, the groups it replaced and
 * the records a full export no longer lists. A document whose bytes Lexvay already held counts as unchanged.
 */
export function syncCountsText(c: AcademicSyncCounts): string[] {
  const created = [
    c.programsCreated ? plural(c.programsCreated, 'program') : '',
    c.coursesCreated ? plural(c.coursesCreated, 'course') : '',
    c.courseVersionsAdded ? plural(c.courseVersionsAdded, 'course version') : '',
    c.groupsCreated ? plural(c.groupsCreated, 'group') : '',
    c.documentsStored ? plural(c.documentsStored, 'document') : '',
  ].filter((part) => part !== '');
  const unchanged = c.programsUnchanged + c.coursesUnchanged + c.groupsUnchanged + c.documentsUnchanged + c.documentsAlreadyHeld;
  return [
    created.length ? `${joined(created)} created` : 'Nothing created',
    `${unchanged} unchanged`,
    `${c.withdrawn} withdrawn`,
    ...(c.groupsReplaced ? [`${plural(c.groupsReplaced, 'group')} replaced`] : []),
    ...(c.notInLastFull ? [`${c.notInLastFull} not in this full export`] : []),
  ];
}

export const MODE_LABEL: Record<NonNullable<AcademicSync['mode']>, string> = { FULL: 'Full', DELTA: 'Delta' };

/** What a role may do with academic sources: everything here is an administrator's; other roles read. */
export interface AcademicActions { readonly add: boolean; readonly sync: boolean; readonly pause: boolean }

export function academicActions(role: Role | null): AcademicActions {
  const admin = role === 'ADMIN';
  return { add: admin, sync: admin, pause: admin };
}

/** A requested sync is in once the source records another attempt than the one it showed when it was asked for. */
export const lastAttemptAt = (source: Pick<AcademicSourceView, 'health'>): string | null => source.health.lastAttemptAt;

/** The words a finished sync is announced with, read from the source the poll returned. */
export function syncOutcomeText(source: Pick<AcademicSourceView, 'label' | 'health' | 'checkpoint'>): string {
  if (source.health.consecutiveFailures > 0) { return `${source.label}: the sync failed.`; }
  return source.checkpoint ? `${source.label} synced, export ${source.checkpoint.exportId}.` : `${source.label} synced.`;
}
