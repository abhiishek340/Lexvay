import { describe, expect, it } from 'vitest';
import { JobResult, ManifestEntry, Proposal, ProgramDocument, ProposeFactsResult, Role } from '../../core/models';
import {
  MANIFEST_KIND_LABEL, alreadyRecorded, canActOnCatalog, catalogDocuments, catalogSummary, creditsText, decisionView, factText, groupProposals,
  manifestTitle, memberText, quantityText, readingCounts, readingText, reasonProblem,
} from './catalog-model';
import { SetupDocument } from './setup-model';

const base = {
  programId: 'p1', documentId: 'd1', filename: 'degree-plan.txt', pageNumber: 1, quote: 'q', charStart: 0, charEnd: 1, parserVersion: 'modern-catalog-1',
  createdAt: '2026-11-28T10:00:00Z', decision: null, applied: [],
};
const total: Proposal = { ...base, id: 't', kind: 'PROGRAM_TOTAL_CREDITS', payload: { credits: 60 } };
const course: Proposal = { ...base, id: 'c', kind: 'REQUIRED_COURSE', payload: { code: 'COUN 650', title: 'Addictions Counseling', credits: { min: 3, max: 3 } } };
const range: Proposal = { ...base, id: 'r', kind: 'REQUIRED_COURSE', payload: { code: 'COUN 610', title: 'Clinical Skills Laboratory', credits: { min: 3, max: 4 } } };
const count: Proposal = {
  ...base, id: 'g', kind: 'CHOICE_GROUP',
  payload: { label: 'Choose 1 of the following', rule: 'CHOOSE_COUNT', minCount: 1, minCredits: null, members: [
    { code: 'COUN 650', title: 'Addictions Counseling', credits: { min: 3, max: 3 } }, { code: 'COUN 660', title: 'Crisis Response', credits: null },
  ] },
};
const credits: Proposal = {
  ...base, id: 'k', kind: 'CHOICE_GROUP',
  payload: { label: 'Choose at least 6 credits from the following', rule: 'CHOOSE_CREDITS', minCount: null, minCredits: 6, members: [
    { code: 'COUN 645', title: 'Group Methods', credits: { min: 3, max: 3 } }, { code: 'COUN 655', title: 'Crisis Response', credits: { min: 3, max: 3 } },
  ] },
};
const practicum: Proposal = { ...base, id: 'p', kind: 'PRACTICUM_HOURS', payload: { hours: 100 } };
const internship: Proposal = { ...base, id: 'i', kind: 'INTERNSHIP_HOURS', payload: { hours: 600 } };
const description: Proposal = { ...base, id: 'x', kind: 'COURSE_DESCRIPTION', payload: { code: 'COUN 601', text: 'Introduces the methods of practice.' } };

describe('catalog proposals in words', () => {
  it('says each kind of fact plainly, as the page states it', () => {
    expect(factText(total)).toBe('60 credits in total');
    expect(factText(course)).toBe('COUN 650 · Addictions Counseling · 3 credits');
    expect(factText(count)).toBe('Choose 1 of COUN 650, COUN 660');
    expect(factText(credits)).toBe('Choose 6 credits of COUN 645, COUN 655');
    expect(factText(practicum)).toBe('100 practicum hours');
    expect(factText(internship)).toBe('600 internship hours');
    expect(factText(description)).toBe('Description of COUN 601');
  });

  it('shows a range as a range and never as one number', () => {
    expect(quantityText({ min: 3, max: 4 })).toBe('3–4');
    expect(quantityText({ min: 3.5, max: 3.5 })).toBe('3.5');
    expect(factText(range)).toBe('COUN 610 · Clinical Skills Laboratory · Credits: 3–4, not recorded until a person sets them');
    expect(factText(range)).not.toMatch(/3\.5/);
  });

  it('names a group member with its credits, or says the page gives none', () => {
    expect(memberText({ code: 'COUN 660', title: 'Crisis Response', credits: null })).toBe('COUN 660 · Crisis Response · credits not stated');
    expect(creditsText({ min: 1, max: 1 })).toBe('1 credit');
    expect(creditsText(null)).toBe('credits not stated');
  });

  it('groups proposals by kind in a fixed order and leaves out empty groups', () => {
    const groups = groupProposals([description, internship, course, total, practicum, range]);
    expect(groups.map((g) => g.heading)).toEqual(['Total credits', 'Required courses', 'Practicum and internship hours', 'Course descriptions']);
    expect(groups[1].proposals.map((p) => p.id)).toEqual(['c', 'r']);
    expect(groups[2].proposals.map((p) => p.id)).toEqual(['i', 'p']);
  });

  it('lists the facts under a heading as the documents read: by file, page and place on the page', () => {
    const at = (id: string, filename: string, pageNumber: number, charStart: number): Proposal => ({ ...course, id, filename, pageNumber, charStart });
    const groups = groupProposals([at('b2', 'b.txt', 1, 0), at('a2', 'a.txt', 2, 0), at('a1b', 'a.txt', 1, 40), at('a1a', 'a.txt', 1, 5)]);
    expect(groups[0].proposals.map((p) => p.id)).toEqual(['a1a', 'a1b', 'a2', 'b2']);
  });
});

describe('where a proposal stands', () => {
  const decided = (outcome: 'ACCEPTED' | 'REJECTED', reason: string | null = null): Proposal => ({
    ...course, decision: { outcome, reason, decidedBy: 'u1', decidedByName: 'Dr. Priya Raman', decidedAt: '2026-11-28T12:00:00Z' },
  });

  it('is a mark and a word: proposed, accepted by whom and when, rejected with the reason', () => {
    expect(decisionView(course)).toEqual({ shape: 'ring', tone: 'quiet', text: 'Proposed' });
    expect(decisionView(decided('ACCEPTED'))).toEqual({ shape: 'disc', tone: 'found', text: 'Accepted by Dr. Priya Raman on 28\u00a0Nov\u00a02026' });
    expect(decisionView(decided('REJECTED', 'Taught in another program'))).toEqual({
      shape: 'open-square', tone: 'neutral', text: 'Rejected by Dr. Priya Raman on 28\u00a0Nov\u00a02026: Taught in another program',
    });
  });

  it('never borrows the missing colour for a rejection', () => {
    expect(decisionView(decided('REJECTED', 'x')).tone).not.toBe('missing');
  });

  it('says when an acceptance found everything already recorded', () => {
    expect(alreadyRecorded({ ...decided('ACCEPTED'), applied: [{ kind: 'COURSE', id: 'c1', effect: 'MATCHED' }] })).toBe(true);
    expect(alreadyRecorded({ ...decided('ACCEPTED'), applied: [{ kind: 'COURSE', id: 'c1', effect: 'CREATED' }] })).toBe(false);
    expect(alreadyRecorded({ ...decided('ACCEPTED'), applied: [] })).toBe(false);
    expect(alreadyRecorded(course)).toBe(false);
  });

  it('sums the step up by what is left to decide', () => {
    expect(catalogSummary([])).toBe('Not read');
    expect(catalogSummary([course, decided('ACCEPTED')])).toBe('1 to decide');
    expect(catalogSummary([decided('ACCEPTED'), decided('REJECTED', 'x')])).toBe('2 decided');
  });
});

describe('who may read a catalog and decide', () => {
  it('is an administrator or a reviewer, as the server has it', () => {
    const roles: Role[] = ['ADMIN', 'REVIEWER', 'CONTRIBUTOR', 'SIGNER'];
    expect(roles.filter(canActOnCatalog)).toEqual(['ADMIN', 'REVIEWER']);
    expect(canActOnCatalog(null)).toBe(false);
  });

  it('offers degree plans and handbooks that an export has not withdrawn', () => {
    const doc = (id: string, kind: string, withdrawn = false): SetupDocument => ({
      state: 'READY',
      document: {
        id, filename: id, kind, courseVersionId: null, courseCode: null, courseTitle: null, catalogYear: null, courseRequired: null, pageCount: 1, current: true,
        createdAt: '', withdrawn: withdrawn ? { exportId: 'e', at: '2026-11-28T00:00:00Z' } : null, origin: null, privacy: null,
      } satisfies ProgramDocument,
    });
    expect(catalogDocuments([doc('a', 'DEGREE_PLAN'), doc('b', 'SYLLABUS'), doc('c', 'HANDBOOK'), doc('d', 'HANDBOOK', true), doc('e', 'ACCREDITATION')])
      .map((d) => d.document.id)).toEqual(['a', 'c']);
  });
});

describe('the reason for a rejection', () => {
  it('is required and at most 500 characters, as the server refuses otherwise', () => {
    expect(reasonProblem('')).toBe('Enter a reason.');
    expect(reasonProblem('   ')).toBe('Enter a reason.');
    expect(reasonProblem('x'.repeat(500))).toBeNull();
    expect(reasonProblem(' ' + 'x'.repeat(500) + ' ')).toBeNull();
    expect(reasonProblem('x'.repeat(501))).toBe('The reason has at most 500 characters.');
  });
});

describe('the result of a reading', () => {
  const found = (proposed: number, dropped: number): ProposeFactsResult => ({ type: 'PROPOSE_ACADEMIC_FACTS', proposed, dropped });

  it('counts what was proposed and what was dropped because its text was not found', () => {
    expect(readingText(found(9, 0))).toBe('9 facts proposed');
    expect(readingText(found(1, 2))).toBe('1 fact proposed, 2 dropped because their text could not be found');
    expect(readingText(found(3, 1))).toBe('3 facts proposed, 1 dropped because its text could not be found');
    expect(readingText(found(0, 0))).toBe('No new facts proposed');
    expect(readingText(null)).toBe('Read. What it found is listed below.');
  });

  it('takes the counts from the job the poller read, and says only that it finished when the job has none', () => {
    const done = (result: JobResult | null) => ({ id: 'j1', status: 'DONE', result });
    expect(readingText(readingCounts(done(found(8, 1))))).toBe('8 facts proposed, 1 dropped because its text could not be found');
    expect(readingText(readingCounts(done(found(0, 0))))).toBe('No new facts proposed');
    expect(readingText(readingCounts(done(null)))).toBe('Read. What it found is listed below.');
  });
});
