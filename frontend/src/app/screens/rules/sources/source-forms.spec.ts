import { describe, expect, it } from 'vitest';
import { problemFieldOf } from '../../../core/problem-field';
import { GOVERNANCE_WORDS, SOURCE_WORDS, emptySourceForm, governanceForm, governanceProblems, parseLines, sourceProblems, toGovernance, toNewRuleSource } from './source-forms';

describe('a list typed one entry per line', () => {
  it('trims each line, drops blank ones and keeps the order', () => {
    expect(parseLines('  board.example.invalid \n\n\r\nrules.example.invalid\r\n   \n')).toEqual(['board.example.invalid', 'rules.example.invalid']);
    expect(parseLines('')).toEqual([]);
    expect(parseLines(' \n \n')).toEqual([]);
  });
});

describe('the governance form', () => {
  const governance = {
    authorityClass: 'ADMIN_RULE' as const, allowedHosts: ['board.example.invalid'], allowedPathPrefixes: ['/rules/', '/forms/'], expectedIdentifiers: ['R156-60e'],
    accessStatus: 'UNREVIEWED' as const, accessNote: null, ownerUserId: null,
  };

  it('edits each list as lines and states the whole governance back, the note null when empty', () => {
    const form = governanceForm(governance);
    expect(form.allowedPathPrefixes).toBe('/rules/\n/forms/');
    expect(toGovernance({ ...form, accessStatus: 'PERMITTED', accessNote: '  Terms read 28 Nov; robots allows /rules/.  ' }))
      .toEqual({ ...governance, accessStatus: 'PERMITTED', accessNote: 'Terms read 28 Nov; robots allows /rules/.' });
    expect(toGovernance({ ...form, accessNote: '   ' }).accessNote).toBeNull();
  });

  it('asks for at least one host, each a host name without scheme, path or port', () => {
    const form = governanceForm(governance);
    expect(governanceProblems(form)).toEqual({});
    expect(governanceProblems({ ...form, allowedHosts: ' \n ' }).allowedHosts).toBe('List at least one host, one per line.');
    expect(governanceProblems({ ...form, allowedHosts: 'https://board.example.invalid/rules' }).allowedHosts).toContain('is not a host name');
    expect(governanceProblems({ ...form, allowedHosts: 'board.example.invalid:443' }).allowedHosts).toContain('is not a host name');
    expect(governanceProblems({ ...form, allowedHosts: '[2001:db8::1]' }).allowedHosts).toBeUndefined();
  });

  it('holds paths to start with a slash and each list to the server limits', () => {
    const form = governanceForm(governance);
    expect(governanceProblems({ ...form, allowedPathPrefixes: 'rules/' }).allowedPathPrefixes).toContain('must start with /');
    expect(governanceProblems({ ...form, allowedPathPrefixes: '/rules and forms' }).allowedPathPrefixes).toContain('must start with /');
    const many = Array.from({ length: 21 }, (_, i) => `id-${i}`).join('\n');
    expect(governanceProblems({ ...form, expectedIdentifiers: many }).expectedIdentifiers).toBe('List at most 20 identifiers.');
    expect(governanceProblems({ ...form, expectedIdentifiers: 'x'.repeat(201) }).expectedIdentifiers).toContain('longer than 200');
    expect(governanceProblems({ ...form, accessNote: 'x'.repeat(2001) }).accessNote).toContain('2 000');
  });

  it('puts the server refusals beside the field they name', () => {
    expect(problemFieldOf('The allowed hosts must include board.example.invalid, the host of this source', GOVERNANCE_WORDS)).toBe('allowedHosts');
    expect(problemFieldOf('The allowed paths must include a prefix of /rules, the path of this source', GOVERNANCE_WORDS)).toBe('allowedPathPrefixes');
    expect(problemFieldOf('The owner must be an active user of this organisation', GOVERNANCE_WORDS)).toBe('ownerUserId');
    expect(problemFieldOf('Invalid request content.', GOVERNANCE_WORDS)).toBeNull();
  });
});

describe('the new source form', () => {
  it('asks for a state, a license type, a label and an http(s) address, and sends them trimmed', () => {
    const empty = emptySourceForm(null, '');
    expect(Object.keys(sourceProblems(empty)).sort()).toEqual(['jurisdictionCode', 'label', 'licenseType', 'url']);
    const filled = { ...emptySourceForm('CO', 'LPC'), label: '  Board rules ', url: ' https://example.invalid/rules ' };
    expect(sourceProblems(filled)).toEqual({});
    expect(sourceProblems({ ...filled, url: 'example.invalid/rules' }).url).toContain('https://');
    expect(toNewRuleSource(filled)).toEqual({ jurisdictionCode: 'CO', licenseType: 'LPC', label: 'Board rules', url: 'https://example.invalid/rules', checkIntervalHours: 168 });
  });

  it('shows an address the server refuses beside the address, and a missing contact above the form', () => {
    expect(problemFieldOf('The host example.invalid cannot be resolved', SOURCE_WORDS)).toBe('url');
    expect(problemFieldOf('The host 10.0.0.1 resolves to an internal address, which is not fetched', SOURCE_WORDS)).toBe('url');
    expect(problemFieldOf('Unknown jurisdiction code: ZZ', SOURCE_WORDS)).toBe('jurisdictionCode');
    expect(problemFieldOf('Set LEXVAY_MONITOR_CONTACT_URL before fetching', SOURCE_WORDS)).toBeNull();
  });
});
