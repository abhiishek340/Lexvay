import { readFileSync } from 'node:fs';
import { Page } from '@playwright/test';
import { expect, test } from './support';

/**
 * The Ledger tokens in a browser (D-733, D-734): every row of the DESIGN.md colour table resolves to its listed colour
 * in the light and the dark theme as --lx-<token>, its --p-lx-* alias resolves to the same colour, and PrimeNG's own
 * variables reach the tokens through the preset's references. The sign-in screen loads the global stylesheet and the
 * preset, so no session is needed. src/app/theme/tokens.spec.ts checks the sheet itself.
 */
const design = readFileSync('../docs/DESIGN.md', 'utf8');
const section = design.slice(design.indexOf('\n## Colour tokens'), design.indexOf('\n## Typography'));
const TABLE = [...section.matchAll(/^\| ([a-z0-9-]+) \| (#[0-9A-F]{6}) \| (#[0-9A-F]{6}) \|/gm)].map(([, name, light, dark]) => ({ name, light, dark }));

/** `#2F4FBF` as getComputedStyle writes it, `rgb(47, 79, 191)`. */
const rgb = (hex: string): string => `rgb(${[1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16)).join(', ')})`;

/** What each value computes to as a probe's `color` (or `box-shadow`) on the page, under the given data-theme. */
async function computed(page: Page, theme: string, property: 'color' | 'boxShadow', values: string[]): Promise<string[]> {
  return page.evaluate(({ theme, property, values }) => {
    document.documentElement.setAttribute('data-theme', theme);
    const probe = document.body.appendChild(document.createElement('i'));
    const out = values.map((value) => { probe.style[property] = value; return getComputedStyle(probe)[property]; });
    probe.remove();
    return out;
  }, { theme, property, values });
}

test('every Ledger token resolves in both themes, under its own name and its PrimeNG-era alias', async ({ page }) => {
  expect(TABLE.map((row) => row.name)).toEqual([
    'paper', 'surface', 'sunken', 'line', 'line-strong', 'line-control', 'ink', 'ink-2', 'ink-3', 'accent', 'accent-wash', 'found', 'missing',
  ]);
  await page.goto('/login');
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();

  for (const theme of ['light', 'dark'] as const) {
    const expected = TABLE.map((row) => rgb(row[theme]));
    expect(await computed(page, theme, 'color', TABLE.map((row) => `var(--lx-${row.name})`)), `--lx-* in ${theme}`).toEqual(expected);
    expect(await computed(page, theme, 'color', TABLE.map((row) => `var(--p-lx-${row.name})`)), `--p-lx-* in ${theme}`).toEqual(expected);

    // The derived hover, and the overlay elevation over the line token, under both names.
    const [hover, hoverAlias] = await computed(page, theme, 'color', ['var(--lx-ink-hover)', 'var(--p-lx-ink-hover)']);
    expect(hoverAlias).toBe(hover);
    expect(hover).not.toBe(expected[TABLE.findIndex((row) => row.name === 'ink')]);
    const [overlay, overlayAlias] = await computed(page, theme, 'boxShadow', ['var(--lx-overlay)', 'var(--p-lx-overlay)']);
    expect(overlayAlias).toBe(overlay);
    expect(overlay).toContain(`${rgb(TABLE.find((row) => row.name === 'line')![theme])} 0px 0px 0px 1px`);

    // PrimeNG holds no colour of its own: its primary, muted text and form-field border are the Ledger tokens.
    const ledger = (name: string): string => expected[TABLE.findIndex((row) => row.name === name)];
    expect(await computed(page, theme, 'color', ['var(--p-primary-color)', 'var(--p-text-muted-color)', 'var(--p-form-field-border-color)']))
      .toEqual([ledger('ink'), ledger('ink-2'), ledger('line-control')]);
  }
});
