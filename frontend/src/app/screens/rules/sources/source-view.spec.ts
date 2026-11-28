import { describe, expect, it } from 'vitest';
import { CheckOutcome, RuleSourceView, SourceHealth } from '../../../core/models';
import {
  checkOffered, groupSources, healthView, hostOf, lastCheckText, nextCheckText, outcomeSentence, outcomeWords, pendingCheck, settleChecks,
  sourceActions, sourceStates,
} from './source-view';
import { POLL_TIMEOUT_MS } from '../../../ui/pending';

const NOW = Date.parse('2026-11-28T12:00:00Z');

const source = (id: string, over: Partial<RuleSourceView> = {}): RuleSourceView => ({
  id, jurisdiction: 'CO', licenseType: 'LPC', label: id, url: 'https://Board.example.invalid/rules', checkIntervalHours: 168, active: true,
  lastCheckedAt: null, lastSuccessAt: null, nextCheckAt: null, consecutiveFailures: 0, createdAt: '2026-11-01T00:00:00Z',
  governance: { authorityClass: 'OTHER', allowedHosts: ['board.example.invalid'], allowedPathPrefixes: [], expectedIdentifiers: [], accessStatus: 'PERMITTED', accessNote: null, ownerUserId: null },
  health: 'HEALTHY', latestCheck: null, ...over,
});

describe('health', () => {
  it('says each health as a word with its tone: found, missing or quiet, nothing else', () => {
    const cases: [SourceHealth, string, string][] = [
      ['HEALTHY', 'Current', 'found'], ['STALE', 'Stale', 'quiet'], ['FAILING', 'Failing, 4 in a row', 'missing'],
      ['BLOCKED', 'Blocked', 'missing'], ['SUSPECT', 'Suspect content', 'missing'], ['UNREVIEWED', 'Not reviewed', 'quiet'],
    ];
    for (const [health, label, tone] of cases) {
      expect(healthView({ health, consecutiveFailures: 4, lastSuccessAt: '2026-11-20T00:00:00Z' })).toMatchObject({ label, tone });
    }
  });

  it('says a stale source that was never read is not read yet, in the same neutral tone and mark', () => {
    const stale = healthView({ health: 'STALE', consecutiveFailures: 0, lastSuccessAt: '2026-11-20T00:00:00Z' });
    const neverRead = healthView({ health: 'STALE', consecutiveFailures: 1, lastSuccessAt: null });

    expect(stale.label).toBe('Stale');
    expect(neverRead).toEqual({ ...stale, label: 'Not read yet' });
    expect(neverRead.tone).toBe('quiet');
  });

  it('keeps every other health as it is when nothing was ever read', () => {
    expect(healthView({ health: 'FAILING', consecutiveFailures: 3, lastSuccessAt: null }).label).toBe('Failing, 3 in a row');
    expect(healthView({ health: 'UNREVIEWED', consecutiveFailures: 0, lastSuccessAt: null }).label).toBe('Not reviewed');
    expect(healthView({ health: 'HEALTHY', consecutiveFailures: 0, lastSuccessAt: null }).label).toBe('Current');
  });

  it('gives every health its own shape, so the word and the shape both carry it', () => {
    const marks = (['HEALTHY', 'STALE', 'FAILING', 'BLOCKED', 'SUSPECT', 'UNREVIEWED'] as const).map((health) => healthView({ health, consecutiveFailures: 3, lastSuccessAt: '2026-11-20T00:00:00Z' }).mark);
    expect(new Set(marks).size).toBe(marks.length);
  });
});

describe('outcome words', () => {
  it('says every outcome of CheckOutcome.java in plain words', () => {
    const cases: [CheckOutcome, string][] = [
      ['UNCHANGED', 'No change'], ['NOT_MODIFIED', 'Not modified'], ['CHANGED', 'Changed, draft created'],
      ['CHANGED_QUEUED', 'Changed, kept behind the waiting draft'], ['DRAFT_EXISTS', 'Changed while a draft waited, not kept'],
      ['BLOCKED_BY_ROBOTS', 'Blocked by robots.txt'], ['FETCH_FAILED', 'Could not fetch'],
    ];
    for (const [outcome, words] of cases) {
      expect(outcomeSentence(outcomeWords(outcome, 'ignored for this outcome'))).toBe(words);
    }
  });

  it('links the draft a change made or waits behind, and gives suspect content its reason', () => {
    expect(outcomeWords('CHANGED', null).link).toBe('draft created');
    expect(outcomeWords('CHANGED_QUEUED', null).link).toBe('the waiting draft');
    expect(outcomeWords('UNCHANGED', null).link).toBeNull();
    expect(outcomeSentence(outcomeWords('SUSPECT_CONTENT', 'R156-60e is missing'))).toBe('Suspect content (R156-60e is missing)');
    expect(outcomeSentence(outcomeWords('SUSPECT_CONTENT', null))).toBe('Suspect content');
  });
});

describe('times', () => {
  it('says the last check as relative time, or that there was none', () => {
    expect(lastCheckText(null, NOW)).toBe('Not checked yet');
    expect(lastCheckText('2026-11-28T11:59:30Z', NOW)).toBe('Just now');
    expect(lastCheckText('2026-11-28T11:48:00Z', NOW)).toBe('12 min ago');
    expect(lastCheckText('2026-11-28T07:00:00Z', NOW)).toBe('5 h ago');
    expect(lastCheckText('2026-11-25T12:00:00Z', NOW)).toBe('3 d ago');
  });

  it('says when the scheduler reads a source next: paused, not scheduled unless permitted, or in how long', () => {
    expect(nextCheckText(source('a', { nextCheckAt: '2026-11-29T09:00:00Z' }), NOW)).toBe('Next in 21 h');
    expect(nextCheckText(source('a', { nextCheckAt: '2026-12-03T12:00:00Z' }), NOW)).toBe('Next in 5 d');
    expect(nextCheckText(source('a', { nextCheckAt: '2026-11-28T11:00:00Z' }), NOW)).toBe('Due now');
    expect(nextCheckText(source('a', { active: false, nextCheckAt: '2026-11-29T09:00:00Z' }), NOW)).toBe('Paused');
    const unreviewed = source('a', { nextCheckAt: '2026-11-29T09:00:00Z' });
    expect(nextCheckText({ ...unreviewed, governance: { ...unreviewed.governance, accessStatus: 'UNREVIEWED' } }, NOW)).toBe('Not scheduled');
  });

  it('names the host of a source in lower case without port, and nothing for an address that is not one', () => {
    expect(hostOf('https://Board.Example.invalid:8443/rules?x=1')).toBe('board.example.invalid');
    expect(hostOf('not an address')).toBe('');
  });
});

describe('grouping', () => {
  const names: Record<string, string> = { CO: 'Colorado', UT: 'Utah', NV: 'Nevada', AZ: 'Arizona' };
  const name = (code: string): string => names[code] ?? code;

  it('groups by state in the order of the state tabs: the targets in program order, then the others by code', () => {
    const sources = [source('nv', { jurisdiction: 'NV' }), source('az', { jurisdiction: 'AZ' }), source('co'), source('ut', { jurisdiction: 'UT' })];
    expect(groupSources(sources, ['UT', 'CO'], name).map((g) => `${g.code} ${g.name}`)).toEqual(['UT Utah', 'CO Colorado', 'AZ Arizona', 'NV Nevada']);
  });

  it('puts paused sources last in their group, each part by label', () => {
    const sources = [source('Board rules', { active: false }), source('Statute'), source('Bulletin'), source('Archive', { active: false })];
    expect(groupSources(sources, ['CO'], name)[0].rows.map((s) => s.label)).toEqual(['Bulletin', 'Statute', 'Archive', 'Board rules']);
  });

  it('offers a tab for every target state, with or without sources, and for any other state that has one', () => {
    expect(sourceStates([source('nv', { jurisdiction: 'NV' })], ['UT', 'CO'])).toEqual(['UT', 'CO', 'NV']);
  });
});

describe('the poller', () => {
  const latest = (checkedAt: string): RuleSourceView['latestCheck'] =>
    ({ checkedAt, outcome: 'FETCH_FAILED', httpStatus: null, detail: 'x', documentId: null, ruleVersionId: null });
  const asked = pendingCheck(source('a', { latestCheck: latest('2026-11-28T10:00:00Z') }), NOW);

  it('waits while the source shows the check it started from', () => {
    expect(settleChecks([asked], [source('a', { latestCheck: latest('2026-11-28T10:00:00Z') })], NOW + 2_000))
      .toEqual({ waiting: [asked], finished: [], timedOut: [] });
  });

  it('stops for a source once its latest check changes, including its very first one', () => {
    expect(settleChecks([asked], [source('a', { latestCheck: latest('2026-11-28T12:00:03Z') })], NOW + 4_000).finished).toEqual([asked]);
    const first = pendingCheck(source('b'), NOW);
    expect(first.since).toBeNull();
    expect(settleChecks([first], [source('b', { latestCheck: latest('2026-11-28T12:00:02Z') })], NOW + 2_000).finished).toEqual([first]);
  });

  it('gives up after a minute, and stops for a source that is gone', () => {
    const unchanged = [source('a', { latestCheck: latest('2026-11-28T10:00:00Z') })];
    expect(settleChecks([asked], unchanged, NOW + POLL_TIMEOUT_MS - 1).waiting).toEqual([asked]);
    expect(settleChecks([asked], unchanged, NOW + POLL_TIMEOUT_MS).timedOut).toEqual([asked]);
    expect(settleChecks([asked], [], NOW + 2_000).finished).toEqual([asked]);
  });
});

describe('roles', () => {
  it('lets reviewers and administrators check and add, and only administrators pause and edit governance', () => {
    expect(sourceActions('ADMIN')).toEqual({ add: true, check: true, pause: true, governance: true });
    expect(sourceActions('REVIEWER')).toEqual({ add: true, check: true, pause: false, governance: false });
    for (const role of ['CONTRIBUTOR', 'SIGNER', null] as const) {
      expect(sourceActions(role)).toEqual({ add: false, check: false, pause: false, governance: false });
    }
  });

  it('never offers a check of a source whose access forbids every request', () => {
    expect([checkOffered('UNREVIEWED'), checkOffered('PERMITTED'), checkOffered('RESTRICTED'), checkOffered('BLOCKED')]).toEqual([true, true, false, false]);
  });
});
