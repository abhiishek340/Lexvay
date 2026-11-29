### LIB-0 — Tokens off PrimeNG (D-733 to D-735)

Work item LIB-0 in `docs/ROADMAP.md`, the first step of D-732. Folded into `DECISIONS.md` by the orchestrator when the item
merges. Frontend only; nothing on screen changes.

**D-733 — The Ledger tokens are plain CSS, `frontend/src/app/theme/tokens.css`, the one source of colour (refines D-081).**
Every row of the DESIGN.md colour table is one custom property `--lx-<token>` written as a `light-dark(light, dark)` pair,
with the derived primary-button hover `--lx-ink-hover` and the overlay elevation `--lx-overlay` beside them. The sheet also
carries the two `color-scheme` rules for `[data-theme]` that those pairs resolve against (they moved from `styles.css`), so it
works with no component library loaded. `styles.css` imports it first. D-081's single-source and `light-dark()` rules stand;
what changes is where the source lives: no longer `theme/tokens.ts` through the preset, but CSS that the preset reads.
- The preset holds no colour value of its own. `lexvayTokens` (still exported by `lexvay-preset.ts`, so the component token
  sets and their call sites are untouched) is now a map of `var(--lx-*)` references, and the neutral ramp Aura reads mirrors
  them as `light-dark(var(--lx-a), var(--lx-b))`. Inside `light-dark()` a token resolves to its own value in the same theme,
  so each step paints exactly what the hex pairs painted. PrimeNG's style engine splits a `light-dark()` value per scheme
  and recombines it; a `var()` passes through it untouched in either half. The handful of ramp shades the table does not
  list, and the mask, stay literal in the preset until LIB-12 deletes it.
- `theme/tokens.ts` is deleted. `tokens.spec.ts` reads `tokens.css` and the DESIGN.md table and holds them to each other
  (D-735). `mix` lives in the spec, which derives `--lx-ink-hover` from ink and paper.
- `styles.css` reads `--lx-*` (44 references). The screens and `ui/` components still read `--p-lx-*`; LIB-1 to LIB-11
  move them as they rebuild each one, as the roadmap says.
- **Rejected:** generating the CSS from `tokens.ts` (a build step for 15 lines, and the source would still be TypeScript);
  keeping `tokens.ts` and testing it against the CSS (two copies of every value); `color-mix()` for the hover shade (the
  browser's float result can round one step away from the hex the hover has today, which is a visible change for no gain).

**D-734 — `--p-lx-*` stays, as plain-CSS aliases in `theme/primeng-aliases.css`, until LIB-12.** Fifteen names, one for
each token in `tokens.css`, each declared as nothing but `var(--lx-<same name>)`. The preset's `extend.lx` block, which
published them through PrimeNG's runtime style, is removed, so the old names no longer depend on PrimeNG starting. They sit
in a file of their own so that LIB-12 deletes one file and one `@import`. `source-scan.spec.ts` now takes the list of
allowed `--p-lx-*` names from that file, and finds `--lx-*` declarations in `tokens.css` as well as outside `theme/`.
- **Rejected:** keeping `extend.lx` with `var()` values (the aliases would still appear only once PrimeNG has injected its
  styles); writing the aliases into `tokens.css` (LIB-12 would have to edit the source instead of deleting a file).

**D-735 — The token contract is tested twice: against the DESIGN.md table in the unit suite, and resolved in a browser.**
`src/app/theme/tokens.spec.ts` parses the "Colour tokens" table of `docs/DESIGN.md`, so the document stays the contract and
the test cannot drift from it. It checks:
- every row is declared, value for value, for both themes;
- no other colour is declared except `ink-hover`, which is derived from ink and paper;
- the overlay is written over `var(--lx-line)`;
- both `color-scheme` rules are present;
- every alias is a bare reference to an existing token, one per token (15);
- the WCAG AA pairs, unchanged.

`frontend/e2e/tokens.spec.ts` opens the sign-in screen and, in the light and the dark theme, computes a probe's colour for
each of the 13 table tokens under `--lx-*` and under `--p-lx-*`. Both must equal the table's hex. It also checks that the
hover and the overlay agree under both names, and that PrimeNG's `--p-primary-color`, `--p-text-muted-color` and
`--p-form-field-border-color` resolve to ink, ink-2 and line-control. This is the check that the preset's references reach
the tokens.

**D-002 addendum (LIB-0).** `@angular/aria` 22.3.0 is pinned exactly in `frontend/package.json`. It is the registry's latest,
published 2026-11-18, MIT, with peer dependencies `@angular/cdk` 22.3.0 and `@angular/core` ^22.0.0 || ^23.0.0, which
matches the pinned `@angular/cdk` 22.3.0 (D-732). No code imports it yet; LIB-4, LIB-5 and LIB-7 (menu, combobox and listbox, tabs and accordion) are its first users.
