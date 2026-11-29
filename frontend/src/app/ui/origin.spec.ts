import { describe, expect, it } from 'vitest';
import { originText, rowOrigin } from './origin';

const origin = (exportId: string | null, sourceId = 's1') => ({ sourceId, sourceLabel: 'Registrar export', exportId });

describe('the origin line', () => {
  it('names the source and the export', () => {
    expect(originText(origin('export-2'))).toBe('From Registrar export, export export-2');
  });

  it('names the source alone for a record from before references named their export', () => {
    expect(originText(origin(null))).toBe('From Registrar export');
  });

  it("is not repeated on a row that has the program's own origin, and is shown when it differs or the program has none", () => {
    expect(rowOrigin(origin('export-1'), origin('export-1'))).toBeNull();
    expect(rowOrigin(origin('export-2'), origin('export-1'))).toBe('From Registrar export, export export-2');
    expect(rowOrigin(origin('export-1', 's2'), origin('export-1'))).toBe('From Registrar export, export export-1');
    expect(rowOrigin(origin('export-1'), null)).toBe('From Registrar export, export export-1');
  });

  it('shows nothing for a record a person created', () => {
    expect(rowOrigin(null, origin('export-1'))).toBeNull();
  });
});
