import { describe, expect, it } from 'vitest';
import { ChangeEvent, Determination } from '../../core/models';
import { affects, changeRow, changeRows, versionDifference } from './change-row';

const names = (code: string): string => ({ CO: 'Colorado', CA: 'California' }[code] ?? code);

const rule: ChangeEvent = {
  id: 'c1', kind: 'RULE_VERSION', oldId: 'r1', newId: 'r2', status: 'OPEN', createdAt: '2026-11-26T10:00:00Z',
  jurisdiction: 'CO', oldLabel: 'Demo rule set - Colorado (fictional) 2026', newLabel: 'Demo rule set - Colorado (fictional) 2026 revision 2',
  newApproved: false, courseCode: null, oldCatalogYear: null, newCatalogYear: null, newVersionHasDocument: false,
  programName: null, groupLabel: null, addedCourses: null, pathwayChange: null, exportId: null, withdrawnRecords: null,
  ruleStatus: null, ruleStatusOn: null, reopenedDeterminationIds: ['d1'],
};
const course: ChangeEvent = {
  ...rule, id: 'c2', kind: 'COURSE_VERSION', status: 'HANDLED', createdAt: '2026-11-27T09:00:00Z', jurisdiction: null, oldLabel: null, newLabel: null,
  courseCode: 'COUN 625', oldCatalogYear: '2026-27', newCatalogYear: '2027-28', newVersionHasDocument: true, reopenedDeterminationIds: [],
};
const pathway: ChangeEvent = {
  ...rule, id: 'c3', kind: 'PATHWAY', createdAt: '2026-11-28T08:00:00Z', jurisdiction: null, oldLabel: null, newLabel: null, newApproved: false,
  programName: 'M.S. Counseling', groupLabel: 'Electives', pathwayChange: 'ADDED', reopenedDeterminationIds: ['d1'],
};
const withdrawal: ChangeEvent = {
  ...rule, id: 'c4', kind: 'WITHDRAWAL', createdAt: '2026-11-28T09:00:00Z', jurisdiction: null, oldLabel: null, newLabel: null,
  programName: 'M.S. Counseling', exportId: 'export-2', withdrawnRecords: 'COUN 650, coun605.txt', reopenedDeterminationIds: ['d1'],
};
const ruleStatus: ChangeEvent = {
  ...rule, id: 'c5', kind: 'RULE_STATUS', createdAt: '2026-11-28T10:00:00Z', newLabel: 'Demo rule set - Colorado (fictional) 2026',
  ruleStatus: 'REPEALED', ruleStatusOn: '2026-12-01',
};
const determination = (id: string, jurisdiction: string): Determination => ({
  id, programId: 'p', jurisdiction, ruleVersionId: 'r1', ruleVersionLabel: 'x', assessmentId: 'a', outcome: 'MEETS', signedBy: 'u',
  signedByName: 'Dana Whitfield', signedAt: '2026-11-20T10:00:00Z', status: 'REOPENED', versionsHash: 'h', courseVersionIds: [], latestReadyReportId: null, latestReadyReportAt: null,
});

describe('version difference', () => {
  it('keeps what differs, with the last shared word when one name extends the other', () => {
    expect(versionDifference('Demo rule set - Colorado (fictional) 2026', 'Demo rule set - Colorado (fictional) 2026 revision 2'))
      .toEqual({ from: '2026', to: '2026 revision 2', added: 'revision 2' });
    expect(versionDifference('Colorado rules 2025', 'Colorado rules 2026')).toEqual({ from: '2025', to: '2026', added: '2026' });
  });

  it('drops a separator left at the start and keeps names that share nothing whole', () => {
    expect(versionDifference('Rules 2025', 'Rules - 2026 draft')).toEqual({ from: '2025', to: '2026 draft', added: '2026 draft' });
    expect(versionDifference('Old board rules', 'New board rules')).toEqual({ from: 'Old board rules', to: 'New board rules', added: 'New board rules' });
    expect(versionDifference('Same', 'Same')).toEqual({ from: 'Same', to: 'Same', added: '' });
  });
});

describe('change row', () => {
  it('says a rule change in one sentence by state, from what to what, with one action and its blocker', () => {
    const row = changeRow(rule, names, [determination('d1', 'CO')]);
    expect(row.subject + row.rest).toBe('Colorado rules changed from 2026 to 2026 revision 2');
    expect(row).toMatchObject({
      subject: 'Colorado rules', name: 'Colorado rules, revision 2', open: true, action: 'Re-run assessment',
      blocker: 'Approve the new requirement list first.', affects: 'Colorado', versionNoun: 'Rule version',
      fromFull: 'Demo rule set - Colorado (fictional) 2026', toFull: 'Demo rule set - Colorado (fictional) 2026 revision 2',
    });
    expect(changeRow({ ...rule, newApproved: true }, names, []).blocker).toBeNull();
  });

  it('says a course change by course and catalog years', () => {
    const row = changeRow(course, names, []);
    expect(row.subject + row.rest).toBe('COUN 625 changed from catalog year 2026-27 to 2027-28');
    expect(row).toMatchObject({
      name: 'COUN 625, new catalog year', open: false, action: 'Re-run matching', blocker: null, affects: 'No signed determination',
      versionNoun: 'Catalog year', fromFull: '2026-27', toFull: '2027-28',
    });
  });

  it('says a pathway change by program and group, added or retired', () => {
    const added = changeRow(pathway, names, [determination('d1', 'CO')]);
    expect(added.subject + added.rest).toBe('M.S. Counseling pathway changed: Electives added');
    expect(added).toMatchObject({
      name: 'M.S. Counseling pathway, Electives added', open: true, action: 'Re-run assessment', blocker: null, affects: 'Colorado',
      versionNoun: 'Pathway group', fromFull: 'Not in the pathway', toFull: 'Electives',
    });
    const retired = changeRow({ ...pathway, pathwayChange: 'RETIRED', reopenedDeterminationIds: [] }, names, []);
    expect(retired.subject + retired.rest).toBe('M.S. Counseling pathway changed: Electives retired');
    expect(retired).toMatchObject({ fromFull: 'Electives', toFull: 'Retired', affects: 'No signed determination' });
    const joined = changeRow({ ...pathway, pathwayChange: 'COURSE_ADDED', addedCourses: 'COUN 650' }, names, []);
    expect(joined.subject + joined.rest).toBe('M.S. Counseling pathway changed: Electives, COUN 650 added');
    expect(joined).toMatchObject({ name: 'M.S. Counseling pathway, Electives, COUN 650 added', fromFull: 'Electives', toFull: 'Electives, COUN 650 added' });
  });

  it('says a withdrawal by program, the codes or file names and the export', () => {
    const row = changeRow(withdrawal, names, [determination('d1', 'CO')]);
    expect(row.subject + row.rest).toBe('M.S. Counseling: COUN 650, coun605.txt withdrawn by export export-2');
    expect(row).toMatchObject({
      name: 'M.S. Counseling withdrawal, COUN 650, coun605.txt', open: true, action: 'Re-run assessment', blocker: null, affects: 'Colorado',
      versionNoun: 'Withdrawn record', fromFull: 'COUN 650, coun605.txt', toFull: 'Withdrawn by export export-2',
    });
  });

  it('says a rule that is no longer in force by state, its status and the date, and offers the re-run without a blocker', () => {
    const row = changeRow(ruleStatus, names, [determination('d1', 'CO')]);
    expect(row.subject + row.rest).toBe('Colorado rules are no longer in force: repealed on 1 Dec 2026');
    expect(row).toMatchObject({
      name: 'Colorado rules, no longer in force', open: true, action: 'Re-run assessment', blocker: null, affects: 'Colorado',
      versionNoun: 'Rule version', fromFull: 'Demo rule set - Colorado (fictional) 2026', becomes: 'Now', toFull: 'Repealed on 1 Dec 2026',
    });
    const expired = changeRow({ ...ruleStatus, ruleStatus: 'EXPIRED', ruleStatusOn: '2027-05-01' }, names, []);
    expect(expired.subject + expired.rest).toBe('Colorado rules are no longer in force: expired on 1 May 2027');
    expect(changeRow(rule, names, []).becomes).toBe('Replaced by');
  });

  it('stays one plain sentence when a version has no name', () => {
    const rules = changeRow({ ...rule, oldLabel: null }, names, []);
    expect([rules.subject + rules.rest, rules.name, rules.fromFull]).toEqual(['Colorado rules have a new version', 'Colorado rules, new version', 'Previous rule version']);
    const courses = changeRow({ ...course, oldCatalogYear: null }, names, []);
    expect(courses.subject + courses.rest).toBe('COUN 625 has a new catalog year');
  });

  it('names reopened determinations of this program and counts the others', () => {
    const here = [determination('d1', 'CO'), determination('d2', 'CA')];
    expect(affects(['d2', 'd1'], names, here)).toBe('California, Colorado');
    expect(affects(['d1', 'x'], names, here)).toBe('Colorado, 1 in another program');
    expect(affects(['x', 'y'], names, here)).toBe('2 in other programs');
  });

  it('lists the newest change first', () => {
    expect(changeRows([rule, course], names, []).map((c) => c.id)).toEqual(['c2', 'c1']);
  });
});
