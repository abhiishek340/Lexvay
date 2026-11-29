### LIB-2 — Overlay primitives on Angular CDK (D-740 to D-743)

Work item LIB-2 in `docs/ROADMAP.md`, the third step of D-732. Folded into `DECISIONS.md` by the orchestrator when the item
merges. Frontend only. PrimeNG's Dialog, ConfirmDialog (with ConfirmationService), Drawer, Tooltip and Popover are gone from
`frontend/src`; their replacements live in `frontend/src/app/ui/overlay/`.

**D-740 — One modal overlay on CDK Dialog, `lx-dialog` on top of it.** `ui/overlay/modal.ts` (`ModalOverlay`) is the one place
a modal overlay is opened, animated, dismissed and closed; `lx-dialog`, `lx-confirm` and `lx-sheet` own a template and call
`sync(open)` from an effect.
- **What CDK does:** `role` and `aria-modal="true"`, the name (`aria-labelledby` the title, or `aria-label`), the focus trap,
  initial focus, focus restore (to the element focused before it opened, unless the owner has moved focus elsewhere), the
  backdrop, the body scroll block, `aria-hidden` on the rest of the page while a modal is open, and closing on a back
  navigation. CDK gives keys only to the topmost overlay, which is what D-265 needed and had to build by hand.
- **What Lexvay decides:** `disableClose` is on, so Escape and the backdrop come back to `ModalOverlay`.
  - Escape closes unless something inside already took the key (`event.defaultPrevented`). This is FIX-10 (D-651) made
    general: PrimeNG's DatePicker marks the Escape that closes its calendar, and a Select stops the key altogether, so
    neither can close the dialog however early it comes. The one-off `keepOpenWhenEscapeWasTaken` handler in
    `new-rule-version` is removed; `new-rule-version.spec.ts` still proves the guarantee on the real dialog, unchanged
    apart from a comment, and `Record status` now has it too.
  - A backdrop click closes only a `dismissable` dialog (the command palette, the sheets). A form never loses what was
    typed to a stray click, as with PrimeNG's `dismissableMask` false.
- **Motion:** the overlay pane fades in and rises 4 px over 150 ms (`lx-overlay-in`), and on closing fades out the same way
  (`lx-overlay-out`) while CDK fades the backdrop. Only then is the overlay disposed. The wait is
  `motionSettled` in `ui/overlay/motion.ts`: the `finished` promises of the pane's own `lx-overlay-*` animations, never an
  `animationend` (which is what left PrimeNG's mask behind under reduced motion, D-265) and never a spinner inside. Under
  `prefers-reduced-motion` the durations are zero and it settles at once; without the Web Animations API (jsdom) at once.
- **`lx-dialog`:** `[(visible)]` (a `model`, so every `[visible]`/`(visibleChange)` call site kept its bindings),
  `header` or `label`, `closeLabel`, `closable`, `width`, `dismissable`, `position` (`center`, or `top` 12 vh down for the
  command palette), `flush` (no body padding, corners clip: the palette), `role`, `describedBy`; outputs `shown` (after the
  opening motion, with focus in place) and `hidden` (after the closing motion). The body is projected (`ng-content`, created
  with the host as PrimeNG's was), the footer is an `ng-template lxDialogFooter` under a hairline (UX-2, D-676). Initial
  focus is the first control of the body, else of the footer, else the close button: PrimeNG's order, so a form starts at
  its first field although the close button is first in Tab order. CDK's `autoFocus` is `'dialog'`, which focuses the dialog
  only when focus is not already inside, so the order of the two render hooks cannot matter. FIX-9 (D-648) holds: `shown`
  follows both, and the report check still focuses its result heading on `shown`.
- **Focus returns to the opener.** PrimeNG's Dialog left focus on the page wherever the browser put it when the dialog went;
  CDK gives it back to the element that had it before opening (or leaves it where the screen moved it, as Requests does
  after an answer, D-265). The opener then shows its focus ring and the page scrolls it into view, which the screenshots show.
- **Layering:** `OVERLAY_DEFAULT_CONFIG` sets `usePopover: false` (app.config.ts). CDK 22 otherwise puts overlays in the
  browser's top layer, where no z-index reaches: PrimeNG's Select lists and DatePicker calendars, still appended to the body,
  would open under the dialog whose field opened them. With the classic overlay container (z-index 1000) PrimeNG's layers
  (1001 and up) stay above it, as they stood above PrimeNG's dialogs. LIB-12 can drop the setting with the last PrimeNG overlay.
- **The page is hidden while a modal is open.** CDK sets `aria-hidden` on the body's other children. PrimeNG set nothing.
  This is the stronger modal and axe accepts it (it reports focusable content under `aria-hidden` as needing review while a
  modal is open, not as a violation). The PrimeNG toast lives in the shell and is hidden too while a dialog is open; every
  toast today is raised after its dialog has closed. LIB-3's own live region must sit outside the shell, or carry
  `aria-live` on a body child, which CDK leaves alone.
- **The mask colour** is still PrimeNG's `--p-mask-background`, read by `.lx-backdrop` (`ui/overlay/overlays.css`), because
  LIB-0 kept the mask in the preset (D-733) and `tokens.css` admits no colour outside the DESIGN.md table. LIB-12 must move
  it into `tokens.css` before it deletes the preset.
- **The command palette** moved onto `lx-dialog` too (label, top, dismissable, flush). It is a Dialog call site; LIB-4 replaces
  its CommandMenu inside the same dialog.
- **Rejected:** `cdkFocusInitial` on the body (CDK then falls back to the dialog itself, and the footer-first rule would need
  a second focus move that races CDK's own); CDK's own Escape handling (it closes on a key the date picker took); waiting on
  `animationend` or a timeout for the close; a per-call-site `dismissable` default of true (CDK's default); keeping
  `theme/dialog-tokens.ts` for PrimeNG (nothing renders a PrimeNG Dialog now, so it and the `dialog`, `confirmdialog` and
  `drawer` token sets are removed, with `theme/drawer-tokens.ts`).

**D-741 — `lx-confirm`: an alertdialog the screen fills in.** `lx-dialog` with `role="alertdialog"`, named by its question and
`aria-describedby` its projected message, which a screen reader reads on opening. The screen draws the buttons in an
`lxDialogFooter` template and decides what each does, so People's confirmations stay open on a refusal and show the server's
answer in place (D-432). A guard that needs the answer calls `ask()`, which resolves true only through `answer(true)` and
false on any other close (Escape, the close button, `answer(false)`).
- **People** (role change, deactivation, reactivation): `[visible]="pending() !== null"`; the question is a `confirmHeader`
  computed from the pending change, with the same words as before. The keyed ConfirmDialog and the screen's
  ConfirmationService provider are gone.
- **Rules** ("Discard unsaved changes to this list?", the CanDeactivate guard): `confirmLeave` returns `discard().ask()`.
  "Keep editing" is the first button and takes focus, as `defaultFocus: 'reject'` did; "Discard changes" is the outlined
  danger button. The close button is still named "Close and keep editing".
- **Rejected:** a `Confirmations` service with PrimeNG's `confirm({...})` shape (the people dialog needs a template with a
  select and an inline error, which a service of options cannot carry, and two ways to confirm would be two components);
  default accept and reject buttons inside `lx-confirm` (they would be PrimeNG buttons in a new primitive while LIB-1 is
  replacing them).

**D-742 — `lx-sheet` is a modal on CDK Dialog at the right; the D-265 workarounds are gone.** It moved from
`shared/sheet/sheet.ts` to `ui/overlay/sheet.ts`, with the same inputs (`heading`, `headingId`, `open`, `size`, `closeLabel`)
and the same `closed` output, so its three users (answer evidence, read a document, record a fact) only changed an import.
CDK positions the pane at the top right; `overlays.css` sizes it (70 % wide or 40 rem plus its 12 px float, the full window
under 1024 px) and the 12 px float is the pane's padding. Each workaround and why it can go:
- *Its own backdrop, because PrimeNG removed its mask on `animationend`:* CDK's backdrop, and a close that waits on
  `motionSettled` (D-740).
- *Escape only for keys pressed inside it, because PrimeNG listened on the whole document:* CDK hands a key to the topmost
  overlay only, so the viewer's range dialog above the sheet takes Escape alone (`sheet.spec.ts` proves it).
- *Focusing the heading after `onShow` with `afterNextRender`:* CDK's `autoFocus: 'first-heading'`.
- *Pass-through to turn PrimeNG's `complementary` panel into a named modal dialog:* CDK's container is the dialog.
- *The Drawer token set registered by each chunk:* none is needed.

**D-743 — `lxTooltip` and `lx-popover` on CDK Overlay.**
- **`lxTooltip`** (`[lxTooltip]`, `lxTooltipPosition`, `lxTooltipDisabled`, `lxTooltipShowDelay`): shown on hover and on focus
  (`focusin`, so a tooltip on a PrimeNG Select host shows when its inner field is focused), hidden when either ends and on
  Escape, which it does not take: a dialog under the tooltip still closes on the same key, as with PrimeNG. The element is
  described by the same text through CDK's AriaDescriber (`aria-describedby` to a hidden message), so the three terms that
  carried an `aria-description` beside a `tooltipEvent="both"` tooltip (Changes' blocked state, Requests' blocked reason,
  Review's check method) lost the attribute, which would now say it twice. A text equal to the element's `aria-label` is not
  added (CDK's rule), which keeps the rail's accessible descriptions to their badge counts. The panel is ink with paper text
  in Meta size, 6 px from its element with a 6 px arrow, flipping to the opposite side before turning; its pane takes no
  pointer. Fourteen call sites: the rail, Demo data, the program switcher, the decision bar (three), the document viewer
  (three), Changes, Requests, Review, Coverage (two).
- **`lx-popover`** (`label`, `focusOnOpen`; `toggle(anchor)`, `show(anchor)`, `hide()`, `contains(node)`, `isOpen`, `anchor`;
  `shown`, `hidden`): a named `role="dialog"` with `aria-modal`, as PrimeNG's Popover was, under its anchor (above when
  there is no room below), left-aligned with it while that fits the window, else right-aligned and pushed to the window's
  left edge when even that does not fit: PrimeNG's rule, which puts Coverage's card flush left on a 400 px window. The width
  is known only once the panel is drawn, so the alignment is chosen after the first placement and applied again), with the 4 px arrow PrimeNG drew 18 px from the
  left and moved towards the anchor when the panel shifts. Focus management is new: opening moves focus to the first control (or
  the panel when it has none) and traps Tab while focus is inside; Escape closes and returns focus to the anchor when focus
  was inside. PrimeNG moved focus only to an `[autofocus]` element, which none of ours had. A click outside it (not on the
  anchor, which toggles it), a scroll of anything that holds the anchor and a window resize close it, as before. Users: the
  account menu, the work queue, Help, and Coverage's cell card with `focusOnOpen` false (it follows the pointer and the arrow
  keys, and its own Escape handling is unchanged).
- The preset no longer carries Aura's popover and tooltip sets; `styles.css` lost the `.p-dialog`, `.p-popover` and
  `.p-tooltip` rules.
- **Initial bundle:** the rail's tooltips bring CDK Overlay and AriaDescriber into `main`: 585.35 kB to 609.00 kB raw,
  152.03 kB to 158.23 kB transfer (production build, before and after). Everything else of `ui/overlay/` loads with the
  chunks that open it. The budget (680 kB warning) holds; PrimeNG's own Tooltip was small only because PrimeNG's base was in
  `main` already, which LIB-12 removes.
- **Rejected:** keeping `aria-description` and the tooltip both (read twice); a `(document:keydown.escape)` listener on every
  tooltip (Coverage has one per row; it listens only while shown); CDK's `close` scroll strategy for the popover (it hears only
  registered `cdkScrollable` containers, not Coverage's scrolling frame).
