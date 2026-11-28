import { describe, expect, it } from 'vitest';
import { LegalStatus } from '../../core/models';
import { legalFacts, legalStatusWord, statusForm, statusProblems, toRuleStatus } from './rule-status-form';

const position = {
  legalStatus: 'IN_FORCE' as LegalStatus, effectiveFrom: '2026-07-01', effectiveTo: null, publishedAt: '2026-06-01', adoptedAt: null,
  datesBasis: 'Fictional demo data',
};

describe('the legal position', () => {
  it('lists status, effective from and to, published and adopted only when set, when the text was observed, and the basis', () => {
    expect(legalFacts(position, null).map((f) => `${f.term}: ${f.value}`)).toEqual([
      'Legal status: In force', 'Effective from: 2026-07-01', 'Effective to: Not recorded', 'Published: 2026-06-01',
      'Text observed: Not recorded', 'Source of the dates: Fictional demo data',
    ]);
    expect(legalFacts(position, null).find((f) => f.term === 'Source of the dates')?.document).toBe(true);
  });

  it('never calls an unknown version in force: every unknown value reads Not recorded', () => {
    const observed = { legalStatus: 'UNKNOWN' as LegalStatus, effectiveFrom: null, effectiveTo: null, publishedAt: null, adoptedAt: null, datesBasis: null };
    const facts = legalFacts(observed, '2026-11-20');
    expect(facts.map((f) => f.value)).toEqual(['Not recorded', 'Not recorded', 'Not recorded', '2026-11-20', 'Not recorded']);
    expect(facts.every((f) => !/in force/i.test(f.value))).toBe(true);
    expect(legalStatusWord('UNKNOWN')).toBe('Not recorded');
  });
});

describe('the status dialog', () => {
  it('starts from the current position', () => {
    expect(statusForm(position)).toEqual({ ...position, datesBasis: 'Fictional demo data' });
    expect(statusForm({ ...position, datesBasis: null }).datesBasis).toBe('');
  });

  it('requires the source of the dates when any date is set, as the server does', () => {
    const undated = { legalStatus: 'PROPOSED' as LegalStatus, effectiveFrom: null, effectiveTo: null, publishedAt: null, adoptedAt: null, datesBasis: '' };
    expect(statusProblems(undated)).toEqual({});
    for (const field of ['effectiveFrom', 'effectiveTo', 'publishedAt', 'adoptedAt'] as const) {
      expect(statusProblems({ ...undated, [field]: '2027-01-01' }).datesBasis).toContain('a date needs its basis');
    }
    expect(statusProblems({ ...undated, adoptedAt: '2027-01-01', datesBasis: '  ' }).datesBasis).toBeDefined();
    expect(statusProblems({ ...undated, adoptedAt: '2027-01-01', datesBasis: 'Fictional notice 4' })).toEqual({});
  });

  it('requires a status, and an end after the start', () => {
    expect(statusProblems({ ...statusForm(position), legalStatus: null }).legalStatus).toBeDefined();
    expect(statusProblems({ ...statusForm(position), effectiveTo: '2026-07-01' }).effectiveTo).toBe('The end date must be after the effective date.');
    expect(statusProblems({ ...statusForm(position), effectiveTo: '2026-07-02' })).toEqual({});
  });

  it('sends empty dates and an empty basis as null, the basis trimmed', () => {
    expect(toRuleStatus({ ...statusForm(position), publishedAt: '', datesBasis: '  Fictional notice 4 ' })).toEqual({
      legalStatus: 'IN_FORCE', effectiveFrom: '2026-07-01', effectiveTo: null, publishedAt: null, adoptedAt: null, datesBasis: 'Fictional notice 4',
    });
    expect(toRuleStatus({ ...statusForm(position), effectiveFrom: null, publishedAt: null, datesBasis: ' ' }).datesBasis).toBeNull();
  });
});
