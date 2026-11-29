## LIB-0 — Tokens off PrimeNG

Branch `lib-0-tokens`, frontend only, no migration, decisions D-733 to D-735 in `docs/decisions/LIB-0.md`. Folded into
`PROGRESS.md` by the orchestrator when the item merges. Nothing on screen changes.

## Built

- **`frontend/src/app/theme/tokens.css`** (D-733): the Ledger tokens as plain CSS custom properties, the one place a colour
  is written. The 13 rows of the DESIGN.md table are `--lx-paper`, `--lx-surface`, `--lx-sunken`, `--lx-line`,
  `--lx-line-strong`, `--lx-line-control`, `--lx-ink`, `--lx-ink-2`, `--lx-ink-3`, `--lx-accent`, `--lx-accent-wash`,
  `--lx-found` and `--lx-missing`. Each is one `light-dark()` pair, as D-081 requires. Beside them are `--lx-ink-hover`
  (derived) and `--lx-overlay` (the elevation), and the `color-scheme` rules for `[data-theme]`. `styles.css` imports the
  sheet first and no longer declares `color-scheme` itself.
- **`frontend/src/app/theme/primeng-aliases.css`** (D-734): the 15 `--p-lx-*` names as bare `var(--lx-*)` references, so
  every screen that still reads them renders unchanged. LIB-12 deletes the file.
- **The preset reads the tokens.** `lexvayTokens` is a map of `var(--lx-*)` references, the neutral ramp mirrors them
  inside `light-dark()`, and `extend.lx` is gone. The component token sets and their call sites are unchanged.
  `theme/tokens.ts` is deleted.
- **`styles.css`** reads `--lx-*` (44 references). Screens and `ui/` components still read `--p-lx-*`; LIB-1 to LIB-11
  move them.
- **`@angular/aria` 22.3.0**, pinned exactly (D-002 addendum in `docs/decisions/LIB-0.md`). Nothing imports it yet.
- **Docs:** DESIGN.md's colour section names `tokens.css` and `--lx-*`, and its elevation is written over `--lx-line`.

## Tests

- `src/app/theme/tokens.spec.ts` (84 tests). It parses the DESIGN.md colour table and `tokens.css` and checks:
  - every row is declared with the same light and dark values;
  - no colour outside the table except `ink-hover`, which equals ink eased 14 % toward paper;
  - the overlay is written over `var(--lx-line)`;
  - both `color-scheme` rules are present;
  - each of the 15 aliases is `var(--lx-<same name>)`, one per token;
  - the WCAG AA text and mark pairs in both themes;
  - the v2 names stay retired.

  Changing one hex in `tokens.css` fails it.
- `src/app/source-scan.spec.ts` takes the allowed `--p-lx-*` names from `primeng-aliases.css`. It also counts the
  declarations in `tokens.css` when it checks that every `var(--lx-*)` is declared.
- `e2e/tokens.spec.ts` runs on the sign-in screen in both themes. For every table token, `var(--lx-*)` and
  `var(--p-lx-*)` must both compute to the table's colour. The hover and the overlay must agree under both names. PrimeNG's
  `--p-primary-color`, `--p-text-muted-color` and `--p-form-field-border-color` must resolve to ink, ink-2 and line-control.

## Screenshots

The screenshot suite (`LEXVAY_SCREENSHOTS=1 LEXVAY_E2E_SLOT=5 make e2e`) ran on `main` before the change and on this
branch after it. The 434 top-level `docs/screens` PNGs were compared pixel by pixel (8-bit RGB, decoded in Python). The
before run rewrote 280 of them (they differ from the committed files); the other 154 are byte-identical in all three
places.
- **177** of the 280 rewritten screenshots are byte-identical before and after, in both themes:
  sign-in, overview and its Help, the shell's menus, work queue and collapsed rail, Review (list, footer, ambiguous,
  signing, viewer, shortcuts), Coverage, Rules (list, detail, approve, edit, compare, new version), eight Program setup
  views, People, Requests and its drawer, and the draft report.
- **103** differ. Each was classified by where it differs and by how much (channel delta per pixel), and crops of every
  kind were inspected. Every cause is something other than colour:
  - text that changes on every run: times in Changes, Audit trail, Register and Review; signing times; versions hashes
    and SHA-256 values; setup links and their expiry;
  - a toast caught or not;
  - a different scroll offset: Rules Compare, and the command palette's list by a fraction of a pixel;
  - anti-aliasing noise, a channel delta of 1 or 2 in at most 2,004 pixels.

  No region changed colour.
- The 100 screenshots in `docs/screens/ux-1`, `ux-2` and `ux-3` had no same-run baseline: the baseline run's copies were
  restored before they were saved. They were compared with the committed files instead. 56 are byte-identical. The rest
  differ in content added since they were committed (UX-3's Catalog step, the seeded governance, times), not in colour.

The screenshots are not committed again, because nothing changed.

## Not done

- The screens and `ui/` components still read `--p-lx-*`, by design: LIB-1 to LIB-11 move each one as they rebuild it,
  and LIB-12 deletes the aliases.
