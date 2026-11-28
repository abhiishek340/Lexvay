import { describe, expect, it } from 'vitest';
import { withdrawnText } from './withdrawn';

describe('the withdrawn line', () => {
  it('names the export and the day it withdrew the record', () => {
    expect(withdrawnText({ exportId: 'fictional-2026-11-29T0200', at: '2026-11-29T02:04:11.5Z' })).toBe('Withdrawn by export fictional-2026-11-29T0200 on 29 Nov 2026');
  });

  it('says the day in UTC, as the server does when it refuses an assessment', () => {
    expect(withdrawnText({ exportId: 'e-2', at: '2026-11-28T23:30:00-05:00' })).toBe('Withdrawn by export e-2 on 29 Nov 2026');
  });
});
