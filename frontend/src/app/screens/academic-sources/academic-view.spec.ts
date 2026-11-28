import { describe, expect, it } from 'vitest';
import { AcademicSourceView, AcademicSyncCounts } from '../../core/models';
import { POLL_TIMEOUT_MS, pendingFrom, settle } from '../../ui/pending';
import {
  academicActions, academicSourceHealth, healthView, lastAttemptAt, nextSyncText, scheduleLabel, scheduleText, sftpAddress, syncCountsText, syncOutcomeText,
} from './academic-view';
import { healthView as ruleHealth } from '../rules/sources/source-view';

const NOW = Date.parse('2026-11-28T12:00:00Z');

const source = (over: Partial<AcademicSourceView> = {}, health: Partial<AcademicSourceView['health']> = {}): AcademicSourceView => ({
  id: 's1', label: 'Registrar export', kind: 'DROP_FOLDER', programScope: null, scheduleMinutes: 1440, active: true,
  connection: { dropPath: 'registrar', host: null, port: null, user: null, remoteDirectory: null, hostKeyFingerprint: null, privateKeyEnv: null },
  health: { lastAttemptAt: null, lastSuccessAt: null, lastError: null, consecutiveFailures: 0, ...health },
  checkpoint: null, nextSyncAt: null, createdAt: '2026-11-01T00:00:00Z', ...over,
});

const ZERO: AcademicSyncCounts = {
  programsCreated: 0, programsUnchanged: 0, coursesCreated: 0, courseVersionsAdded: 0, coursesUnchanged: 0, groupsCreated: 0, groupsReplaced: 0,
  groupsUnchanged: 0, documentsStored: 0, documentsAlreadyHeld: 0, documentsUnchanged: 0, withdrawn: 0, outOfScope: 0, notInLastFull: 0, warnings: 0,
};

describe('health', () => {
  it('derives the health from the attempts: never synced, current, stale after twice the schedule, failing', () => {
    expect(academicSourceHealth(source(), NOW)).toBe('NOT_SYNCED');
    expect(academicSourceHealth(source({}, { lastAttemptAt: '2026-11-28T02:00:00Z', lastSuccessAt: '2026-11-28T02:00:00Z' }), NOW)).toBe('CURRENT');
    expect(academicSourceHealth(source({}, { lastAttemptAt: '2026-11-26T12:00:01Z', lastSuccessAt: '2026-11-26T12:00:01Z' }), NOW)).toBe('CURRENT');
    expect(academicSourceHealth(source({}, { lastAttemptAt: '2026-11-26T11:59:00Z', lastSuccessAt: '2026-11-26T11:59:00Z' }), NOW)).toBe('STALE');
    expect(academicSourceHealth(source({}, { lastAttemptAt: '2026-11-28T02:00:00Z', lastSuccessAt: '2026-11-27T02:00:00Z', consecutiveFailures: 1 }), NOW)).toBe('FAILING');
  });

  it('never calls a source current that has not been read, even when its first sync failed (FIX-11)', () => {
    expect(academicSourceHealth(source({}, { lastAttemptAt: '2026-11-28T02:00:00Z', consecutiveFailures: 1 }), NOW)).toBe('FAILING');
    expect(academicSourceHealth(source({ createdAt: '2026-11-28T11:59:00Z' }), NOW)).toBe('NOT_SYNCED');
  });

  it('lets a paused source age like any other', () => {
    expect(academicSourceHealth(source({ active: false }, { lastSuccessAt: '2026-11-20T00:00:00Z' }), NOW)).toBe('STALE');
  });

  it('says each health in FIX-11 words with its tone: found for current, missing for failing, quiet otherwise', () => {
    const cases: [Partial<AcademicSourceView['health']>, string, string][] = [
      [{}, 'Not synced yet', 'quiet'],
      [{ lastSuccessAt: '2026-11-28T02:00:00Z' }, 'Current', 'found'],
      [{ lastSuccessAt: '2026-11-20T02:00:00Z' }, 'Stale', 'quiet'],
      [{ lastSuccessAt: '2026-11-20T02:00:00Z', consecutiveFailures: 2 }, 'Failing, 2 in a row', 'missing'],
    ];
    for (const [health, label, tone] of cases) {
      expect(healthView(source({}, health), NOW)).toMatchObject({ label, tone });
    }
  });

  it('draws "never read" and "stale" with the rule sources\' marks: one mark for one meaning on both screens', () => {
    const rule = (lastSuccessAt: string | null) => ruleHealth({ health: 'STALE', consecutiveFailures: 0, lastSuccessAt });
    const { mark, tone } = rule(null);
    expect(healthView(source(), NOW)).toMatchObject({ mark, tone });
    expect(healthView(source({}, { lastSuccessAt: '2026-11-20T02:00:00Z' }), NOW)).toMatchObject({ mark: rule('2026-11-20T02:00:00Z').mark, tone: rule('x').tone });
    expect(ruleHealth({ health: 'HEALTHY', consecutiveFailures: 0, lastSuccessAt: 'x' }).mark).toBe(healthView(source({}, { lastSuccessAt: '2026-11-28T02:00:00Z' }), NOW).mark);
    expect(ruleHealth({ health: 'FAILING', consecutiveFailures: 3, lastSuccessAt: 'x' }).mark).toBe(healthView(source({}, { consecutiveFailures: 1 }), NOW).mark);
  });
});

describe('the row', () => {
  it('names an SFTP server by its host, with the port only when it is not 22', () => {
    expect(sftpAddress({ host: 'sftp.registrar.example', port: 22 })).toBe('sftp.registrar.example');
    expect(sftpAddress({ host: 'sftp.registrar.example', port: 2222 })).toBe('sftp.registrar.example:2222');
  });

  it('says the schedule in words, or that the source is paused', () => {
    expect(scheduleLabel(60)).toBe('Hourly');
    expect(scheduleLabel(1440)).toBe('Daily');
    expect(scheduleLabel(10_080)).toBe('Weekly');
    expect(scheduleLabel(2880)).toBe('Every 2 d');
    expect(scheduleLabel(120)).toBe('Every 2 h');
    expect(scheduleLabel(45)).toBe('Every 45 min');
    expect(scheduleText(source())).toBe('Daily');
    expect(scheduleText(source({ active: false }))).toBe('Paused');
  });

  it('says when the next sync runs', () => {
    expect(nextSyncText(source({ nextSyncAt: '2026-11-29T02:00:00Z' }), NOW)).toBe('In 14 h');
    expect(nextSyncText(source({ nextSyncAt: '2026-11-28T11:00:00Z' }), NOW)).toBe('Due now');
    expect(nextSyncText(source({ active: false, nextSyncAt: '2026-11-29T02:00:00Z' }), NOW)).toBe('Not while paused');
  });
});

describe('sync counts', () => {
  it('says what a first full export created, then what it left and withdrew', () => {
    expect(syncCountsText({ ...ZERO, programsCreated: 1, coursesCreated: 3, groupsCreated: 2, documentsStored: 1 }))
      .toEqual(['1 program, 3 courses, 2 groups and 1 document created', '0 unchanged', '0 withdrawn']);
  });

  it('counts a document already held as unchanged, and names replaced groups and records a full export left out', () => {
    expect(syncCountsText({ ...ZERO, coursesUnchanged: 3, programsUnchanged: 1, documentsAlreadyHeld: 1, groupsReplaced: 1, notInLastFull: 2, withdrawn: 1 }))
      .toEqual(['Nothing created', '5 unchanged', '1 withdrawn', '1 group replaced', '2 not in this full export']);
  });

  it('joins two parts with "and" and names course versions', () => {
    expect(syncCountsText({ ...ZERO, courseVersionsAdded: 2, documentsStored: 2 })[0]).toBe('2 course versions and 2 documents created');
  });
});

describe('roles', () => {
  it('lets administrators add, sync, pause and resume; every other role reads', () => {
    expect(academicActions('ADMIN')).toEqual({ add: true, sync: true, pause: true });
    for (const role of ['REVIEWER', 'SIGNER', 'CONTRIBUTOR', null] as const) {
      expect(academicActions(role)).toEqual({ add: false, sync: false, pause: false });
    }
  });
});

describe('Sync now', () => {
  const asked = pendingFrom('s1', '2026-11-28T02:00:00Z', NOW);

  it('waits while the source shows the attempt it started from, and stops once another is recorded', () => {
    const before = [source({}, { lastAttemptAt: '2026-11-28T02:00:00Z' })];
    expect(settle([asked], before, lastAttemptAt, NOW + 2_000).waiting).toEqual([asked]);
    expect(settle([asked], [source({}, { lastAttemptAt: '2026-11-28T12:00:03Z' })], lastAttemptAt, NOW + 4_000).finished).toEqual([asked]);
    expect(settle([asked], before, lastAttemptAt, NOW + POLL_TIMEOUT_MS).timedOut).toEqual([asked]);
  });

  it('says how the sync ended', () => {
    expect(syncOutcomeText(source({ checkpoint: { exportId: 'e-1', generatedAt: '2026-11-28T02:00:00Z' } }, { lastSuccessAt: '2026-11-28T12:00:03Z' })))
      .toBe('Registrar export synced, export e-1.');
    expect(syncOutcomeText(source({}, { consecutiveFailures: 1 }))).toBe('Registrar export: the sync failed.');
  });
});
