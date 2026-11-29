import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

/**
 * The Ledger token contract (docs/DESIGN.md "Colour tokens", D-733 and D-734). theme/tokens.css is the one source of
 * colour: this spec holds it to the DESIGN.md table value for value in both themes, checks that every --p-lx-* alias
 * is a bare reference to a token that exists, and proves the table's text and mark pairs reach WCAG AA.
 * e2e/tokens.spec.ts checks that the same names resolve in a browser.
 */
const THEME = resolve(process.cwd(), 'src', 'app', 'theme');
const read = (path: string): string => readFileSync(path, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
const SHEET = read(resolve(THEME, 'tokens.css'));
const ALIASES = read(resolve(THEME, 'primeng-aliases.css'));
const DESIGN = readFileSync(resolve(process.cwd(), '..', 'docs', 'DESIGN.md'), 'utf8');

interface Pair { readonly light: string; readonly dark: string }

/** The custom properties a sheet declares, by name without the prefix: `--lx-ink-2: light-dark(…)` is `ink-2`. */
const declarations = (css: string, prefix: string): Map<string, string> =>
  new Map([...css.matchAll(new RegExp(`${prefix}([a-z0-9-]+)\\s*:\\s*([^;]+);`, 'g'))].map((m) => [m[1], m[2].trim()]));

const TOKENS = declarations(SHEET, '--lx-');
/** The tokens that are one light-dark() pair of hex colours. */
const PALETTE = new Map<string, Pair>([...TOKENS].flatMap(([name, value]) => {
  const pair = /^light-dark\((#[0-9A-F]{6}), (#[0-9A-F]{6})\)$/.exec(value);
  return pair ? [[name, { light: pair[1], dark: pair[2] }]] : [];
}));
const colour = (name: string): Pair => {
  const pair = PALETTE.get(name);
  if (!pair) { throw new Error(`tokens.css declares no colour --lx-${name}`); }
  return pair;
};

/** The DESIGN.md "Colour tokens" table: `| ink-2 | #5A5D63 | #A3A6AD | secondary text … |`. */
const section = DESIGN.slice(DESIGN.indexOf('\n## Colour tokens'));
const TABLE = new Map<string, Pair>([...section.slice(0, section.indexOf('\n## ', 1)).matchAll(/^\| ([a-z0-9-]+) \| (#[0-9A-F]{6}) \| (#[0-9A-F]{6}) \|/gm)]
  .map((m) => [m[1], { light: m[2], dark: m[3] }]));

/** `amount` of `fg` over `bg` (0 to 1), in sRGB, rounded to a hex colour. */
function mix(fg: string, bg: string, amount: number): string {
  const channel = (hex: string, i: number): number => parseInt(hex.slice(1 + i * 2, 3 + i * 2), 16);
  return `#${[0, 1, 2].map((i) => Math.round(channel(fg, i) * amount + channel(bg, i) * (1 - amount)).toString(16).padStart(2, '0')).join('').toUpperCase()}`;
}

/** WCAG 2.1 relative luminance and contrast ratio. */
function luminance(hex: string): number {
  const [r, g, b] = [0, 1, 2].map((i) => {
    const c = parseInt(hex.slice(1 + i * 2, 3 + i * 2), 16) / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/** text: 4.5 (WCAG 1.4.3); mark: 3.0 for status marks, icons and the focus ring (1.4.11). */
type Use = 'text' | 'mark';
const MINIMUM: Record<Use, number> = { text: 4.5, mark: 3 };

/** Every background text or a mark sits on: the page, panels, hover and selected rows. */
const GROUNDS = ['paper', 'surface', 'sunken', 'accent-wash'];
/**
 * The DESIGN.md table's text and mark pairs. ink-3 is decorative (rules, disabled, the not-reviewed mark beside its
 * word) and line-strong a hairline, so neither is a text pair. line-control is the border that identifies a field, so it
 * is held to the 3:1 of WCAG 1.4.11 against the page and the field's own fill.
 */
const PAIRS: [string, string[], Use][] = [
  ['ink', GROUNDS, 'text'],
  ['ink-2', GROUNDS, 'text'],
  ['accent', GROUNDS, 'text'],
  ['found', GROUNDS, 'text'],
  ['missing', GROUNDS, 'text'],
  // The primary button: paper on ink, at rest and under the pointer.
  ['paper', ['ink', 'ink-hover'], 'text'],
  // The focus ring and the status marks against every ground.
  ['accent', GROUNDS, 'mark'],
  ['ink-2', GROUNDS, 'mark'],
  ['line-control', ['paper', 'surface'], 'mark'],
];

describe('design tokens', () => {
  it('reads the thirteen rows of the DESIGN.md table', () => {
    expect([...TABLE.keys()]).toEqual([
      'paper', 'surface', 'sunken', 'line', 'line-strong', 'line-control', 'ink', 'ink-2', 'ink-3', 'accent', 'accent-wash', 'found', 'missing',
    ]);
  });

  for (const [name, pair] of TABLE) {
    it(`declares --lx-${name} for the light and the dark theme as DESIGN.md lists it`, () => {
      expect(PALETTE.get(name)).toEqual(pair);
    });
  }

  it('declares no colour outside the table but the primary button hover, ink eased 14 % toward paper', () => {
    expect([...PALETTE.keys()].filter((name) => !TABLE.has(name))).toEqual(['ink-hover']);
    const [ink, paper] = [colour('ink'), colour('paper')];
    expect(colour('ink-hover')).toEqual({ light: mix(ink.light, paper.light, 0.86), dark: mix(ink.dark, paper.dark, 0.86) });
  });

  it('declares the one overlay elevation over the line token', () => {
    expect(TOKENS.get('overlay')).toBe('0 12px 32px -8px light-dark(rgb(20 21 23 / .14), rgb(0 0 0 / .5)), 0 0 0 1px var(--lx-line)');
    expect([...TOKENS.keys()].filter((name) => !PALETTE.has(name))).toEqual(['overlay']);
  });

  it('sets the color-scheme each light-dark() pair resolves against from data-theme', () => {
    expect(SHEET).toContain(":root[data-theme='light'] { color-scheme: light; }");
    expect(SHEET).toContain(":root[data-theme='dark'] { color-scheme: dark; }");
  });

  it('keeps every --p-lx-* name as a bare reference to its --lx-* token, one for each token', () => {
    const aliases = declarations(ALIASES, '--p-lx-');
    expect([...aliases.keys()]).toEqual([...TOKENS.keys()]);
    for (const [name, value] of aliases) { expect(value, `--p-lx-${name}`).toBe(`var(--lx-${name})`); }
    expect(aliases.size).toBe(15);
  });

  for (const theme of ['light', 'dark'] as const) {
    for (const [fg, backgrounds, use] of PAIRS) {
      for (const bg of backgrounds) {
        it(`${fg} on ${bg} reaches ${MINIMUM[use]}:1 as ${use} in the ${theme} theme`, () => {
          expect(contrast(colour(fg)[theme], colour(bg)[theme])).toBeGreaterThanOrEqual(MINIMUM[use]);
        });
      }
    }
  }

  it('retires every v2 colour token', () => {
    for (const retired of ['ground', 'surface-2', 'raised', 'text', 'text-2', 'text-3', 'accent-tint', 'ambiguous', 'neutral', 'seal', 'on-accent']) {
      expect(TOKENS.has(retired), retired).toBe(false);
    }
  });

  it('mixes colours channel by channel', () => {
    expect(mix('#000000', '#FFFFFF', 0.5)).toBe('#808080');
    expect(mix('#2D7A53', '#FFFFFF', 0.1)).toBe('#EAF2EE');
  });
});
