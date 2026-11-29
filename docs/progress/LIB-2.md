## LIB-2 — Overlay primitives on Angular CDK

Branch `lib-2-overlays`, frontend only, no migration, decisions D-740 to D-743 in `docs/decisions/LIB-2.md`. Folded into
`PROGRESS.md` by the orchestrator when the item merges. Nothing on screen changes except the close button's glyph and the
focus that now returns to a dialog's opener.

## Built

- **`frontend/src/app/ui/overlay/`**, all on `@angular/cdk` (no PrimeNG import):
  - `modal.ts`: `ModalOverlay`, the one way a modal overlay opens, fades, takes Escape and the backdrop, and closes (D-740).
  - `dialog.ts`: `lx-dialog` and `LxDialogFooter` (D-740); `confirm.ts`: `lx-confirm`, an alertdialog with `ask()` (D-741);
    `sheet.ts`: `lx-sheet`, moved from `shared/sheet/` with the same inputs and output (D-742).
  - `popover.ts`: `lx-popover`; `tooltip.ts`: `lxTooltip` and its panel (D-743).
  - `motion.ts`: `motionSettled` (waits for the pane's own fade, never `animationend`) and `firstTabbable`.
  - `overlays.css`, imported by `styles.css`: the backdrop, the panes' 150 ms fade and 4 px rise in and out, the sheet's
    pane sizes, the tooltip pane that takes no pointer.
  - `testing.ts`: the jsdom box shim and the settle helper the five specs share.
- **Call sites** (PrimeNG Dialog, ConfirmDialog with ConfirmationService, Drawer, Tooltip and Popover are no longer imported
  anywhere in `frontend/src`):
  - `lx-dialog`: New rule version, Record status, Approve requirements, Add source (rule sources), Edit governance, Add
    source (academic), Add course, New catalog year, Reject proposed fact, Add person and its setup link, Sign, Check a file,
    the viewer's range dialog, and the command palette (label, top, dismissable, flush).
  - `lx-confirm`: People's role change, deactivation and reactivation; Rules' "Discard unsaved changes to this list?" guard.
  - `lx-sheet`: Provide evidence, read a document, record a fact (an import each).
  - `lx-popover`: the account menu, the work queue, Help, Coverage's cell card.
  - `lxTooltip`: the rail, Demo data, the program switcher, the decision bar, the document viewer, Changes, Requests,
    Review's check method, Coverage's column codes and clipped titles.
- **Removed:** `shared/sheet/sheet.ts`, `theme/dialog-tokens.ts`, `theme/drawer-tokens.ts`; the `dialog`, `drawer` and
  `confirmdialog` token sets from five screen theme files and two components; Aura's popover and tooltip sets from the preset;
  `.p-dialog`, `.p-popover` and `.p-tooltip` rules from `styles.css`; the `keepOpenWhenEscapeWasTaken` handler of New rule
  version (the dialog now leaves every Escape something inside took, D-740); three `aria-description` attributes the tooltip
  now provides as `aria-describedby` (D-743).
- `app.config.ts` keeps CDK overlays out of the browser's top layer while PrimeNG still draws select lists on the body.

## Tests

- **Vitest, one spec per primitive** (27 tests), in jsdom with every element given a box so CDK's focus checks apply:
  - `dialog.spec.ts`: role, `aria-modal`, name; first control of the body, else the footer; the trap's anchors send focus
    round; Escape closes and returns focus to the opener; an Escape a control took leaves it open; the backdrop closes only a
    dismissable dialog; the close button and the owner close it; the page is `aria-hidden` only while it is open.
  - `confirm.spec.ts`: `alertdialog`, `aria-modal`, named by the question, described by the message; focus on the first
    answer and the trap; `ask()` answers true only from accept, false on Escape, reject and the close button; focus returns.
  - `sheet.spec.ts`: a modal dialog named by its heading, which takes focus; the trap; Escape, the close button and the
    backdrop ask to close and focus returns; a dialog opened above it takes Escape alone (D-265).
  - `popover.spec.ts`: a named modal dialog that focuses its first control; the trap; Escape closes and returns focus to the
    anchor; the anchor toggles it, a click outside closes it; a card that does not take focus, and moves to a new anchor.
  - `tooltip.spec.ts`: describes its element by the same text; shows on focus and hover after its delay; Escape hides it and
    still closes the dialog under it; switched off it shows and describes nothing; an `aria-label` is not repeated.
- `new-rule-version.spec.ts` (FIX-10) passes on the new dialog unchanged apart from a comment, without the call-site handler.
- `icons.spec.ts` names the dialog and the sheet as a unit that registers its own close icon.
- **End-to-end:**
  - `academic.spec.ts`'s footer check (every form dialog at 400 px) reads the body and footer by `data-testid`
    (`dialog-body`, `dialog-footer`) and waits for every animation on the page to end.
  - `report-check.spec.ts`'s FIX-9 test slows the pane that holds `[role="dialog"]` instead of `.p-dialog`.
  - `coverage.spec.ts` and `screens.spec.ts` find the cell card by its role instead of `.lx-cell-card`.
  - `support.ts` `goTo` waits for the rail link or More screens to be in the accessibility tree: a dialog fading out
    (150 ms) still hides the page, and the old `isVisible()` check then took neither.
  - `viewer.spec.ts` types the range offsets key by key, as the two other range tests do. PrimeNG's InputNumber updates its
    model on keys and on blur; `fill()` sends neither, and the test passed only because PrimeNG's dialog moved focus to the
    first field when its opening animation ended, after the fill, which blurred the second field.
