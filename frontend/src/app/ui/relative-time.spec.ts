import { describe, expect, it } from 'vitest';
import { ago, span } from './relative-time';

const NOW = Date.parse('2026-11-28T12:00:00Z');

describe('relative time', () => {
  it('says a span in its largest whole unit, in hours up to two days', () => {
    expect(span(30_000)).toBe('1 min');
    expect(span(12 * 60_000)).toBe('12 min');
    expect(span(47 * 3_600_000)).toBe('47 h');
    expect(span(49 * 3_600_000)).toBe('2 d');
  });

  it('says how long ago an instant was, or just now under a minute', () => {
    expect(ago('2026-11-28T11:59:30Z', NOW)).toBe('Just now');
    expect(ago('2026-11-28T11:48:00Z', NOW)).toBe('12 min ago');
    expect(ago('2026-11-25T12:00:00Z', NOW)).toBe('3 d ago');
  });
});
