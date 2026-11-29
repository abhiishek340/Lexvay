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

## Merged with LIB-1

LIB-1 (D-736 to D-739) landed on `main` first. In the merge every overlay is LIB-2's and every button, message, field and
skeleton inside it is LIB-1's: the dialog footers and the two confirmations (People, Rules' discard guard) draw `lx-btn`
classes, with `[attr.aria-busy]` on the busy submit buttons, and the document viewer's tool buttons carry `lxTooltip`. The
screen token sets drop what neither side still renders (`dialog`, `drawer`, `confirmdialog`, and LIB-1's message, skeleton,
textarea, radio, icon field and text field where it removed them). `styles.css` keeps LIB-1's `primitives` layer and loses the
last `.p-dialog-title` rule. `source-scan.spec.ts` gains a second scan, beside LIB-1's, that fails on any import of PrimeNG's
Dialog, ConfirmDialog, Drawer, Tooltip or Popover, a `<p-dialog>`, `<p-confirmdialog>`, `<p-drawer>` or `<p-popover>`, or a
`pTooltip` in `src`.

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

## Screenshots

The screenshot suite (`LEXVAY_SCREENSHOTS=1 LEXVAY_E2E_SLOT=1 make e2e`) ran on the base of this branch (LIB-0's tip, an
exported copy of the tree) and on this branch after the last change. The 404 PNGs the second run wrote were compared pixel
by pixel with the first run's (8-bit RGB decoded with zlib, the largest channel delta per pixel; a delta of 1 or 2 is
counted apart, since a blurred shadow rasterizes a level differently from run to run). Where a region differed, the after
image was also compared at shifts of up to 3 px, which tells a moved box from changed content.
- **166 are identical.** Among them the work queue, the account menu, the shell, both Coverage cards (at 1440 and, after the
  fix below, at 400 px) and every tooltip-bearing screen.
- **No dialog, sheet, popover or tooltip moved.** At zero shift every overlay's edges, borders, hairlines and text lie on the
  same pixels; the shadows differ by one level at most.
- **51 differ only by the close button's glyph** (47 to 57 pixels in its 10 px square): every form dialog, the approve and
  signing dialogs and the sheets. It is now Phosphor's X at 16 px, the design system's icon set, where PrimeNG drew its own.
- **Focus that now returns** (D-740), seen in three: the fact sheet shows the ring on "Select passage by character range"
  after the range dialog closed; New catalog year sits over a page scrolled to the Add course button, which got focus back
  from the dialog before it; and the role change shows the ring on its New role select, its first control (D-740's focus
  order), where PrimeNG's ConfirmDialog left focus on the dialog.
- **Text antialiasing without movement:** Help's popover (the panel's box, rules and key frames on the same pixels; the glyphs
  rasterize at another sub-pixel phase because CDK and PrimeNG round the anchor's fractional left differently), and the
  command palette's result rows, which the first run caught at about 95 % of CommandMenu's own fade (the input row above
  them is identical).
- **Run-to-run content**, as LIB-0 found: the runs crossed midnight, so created and asked dates read 29 Nov instead of 28 Nov;
  times in Changes, Audit trail, Register, Sources and the signatures; versions hashes and report fingerprints (the report
  check results); the setup link's code and expiry; a toast caught or not; and Add source on Rules, whose License type is
  filled in this run because the program had loaded before the click (one message fewer, so the dialog is 24 px shorter and
  still centred).
- **Fixed during the comparison:** at 400 px Coverage's card ran off the right edge; the popover now applies PrimeNG's rule
  (D-743) and both Coverage card screenshots at 400 px are identical.

The screenshots are not committed: nothing is meant to look different.
