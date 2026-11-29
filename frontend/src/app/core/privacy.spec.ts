import { describe, expect, it } from 'vitest';
import { isHeld, privacyLine } from './privacy';

describe('privacy', () => {
  it('holds a flagged or withdrawn document and releases a confirmed one', () => {
    expect(isHeld(null)).toBe(false);
    expect(isHeld({ kind: 'SCREEN_FLAGGED', reasons: ['SSN_SHAPE'] })).toBe(true);
    expect(isHeld({ kind: 'WITHDRAWN', reasons: ['SSN_SHAPE'] })).toBe(true);
    expect(isHeld({ kind: 'CONFIRMED_CLEAN', reasons: ['SSN_SHAPE'] })).toBe(false);
  });

  it('names the rules in words and never invents what matched', () => {
    expect(privacyLine({ kind: 'SCREEN_FLAGGED', reasons: ['ROSTER_HEADING', 'DATE_OF_BIRTH'] }))
      .toBe('Held for privacy review: a roster or grade heading, a date of birth');
    expect(privacyLine({ kind: 'WITHDRAWN', reasons: ['SOMETHING_NEW'] })).toBe('Withdrawn, it holds student data: student data');
    expect(privacyLine({ kind: 'CONFIRMED_CLEAN', reasons: ['MANY_PERSON_NAMES'] }))
      .toBe('Checked by an administrator, no student data (held for: many personal names)');
  });
});
