### LIB-3 — Toast (D-744 to D-747)

Work item LIB-3 in `docs/ROADMAP.md`, the toast of D-732 ("our own live-region toast"). Folded into `DECISIONS.md` by the
orchestrator when the item merges. Frontend only.

**D-744 — A `Toasts` service and an `lx-toast` stack replace PrimeNG's Toast and MessageService.** Both live in
`frontend/src/app/ui/toast/`.
- `Toasts` (`toasts.ts`) is a root service. `add({ severity, summary, detail })` keeps MessageService's shape, so each of
  the 14 call sites changed only its import and `inject(MessageService)` became `inject(Toasts)`; the calls are
  untouched. The other methods are `dismiss(id)`, `pause()` and `resume()`, with `all`, a signal of the toasts on
  screen. It owns the clocks: 4 s each (`TOAST_LIFE_MS`), counted only while not paused, then a 150 ms fade
  (`TOAST_FADE_MS`), or none under reduced motion (`MotionPreferences`).
- `ToastStack` (`toast.ts`, selector `lx-toast`) renders the stack. `provideToastStack()` (in `app.config.ts`) creates it
  at start-up and appends it to `<body>`, beside the app; it is no longer an `@defer (on idle)` block in the shell (D-745).
- Severity is `'success' | 'info' | 'error'`. The rules screen's `Notice` type also allowed `'warn'`, which nothing ever
  sent, so it is narrowed to match. There is no warning colour (DESIGN.md).
- `MessageService` is no longer provided (`app.config.ts`, `app.spec.ts`). `shell/shell-toast.ts` and its component token
  set are deleted. The `.p-toast` rules in `styles.css` are gone: the overlay animation list and the print rule.
- **Bundle:** phosphorX moves from `PROGRAM_SETUP_ICONS` into the generated `SHELL_ICONS`, because the stack is in the
  initial bundle; LIB-2's `lx-dialog` and `lx-sheet` therefore drop their own registration of it (`CLOSE_ICONS`).
  Production build, measured before LIB-1 and LIB-2 merged: the initial `main` is 577.7 kB raw / 150.2 kB transfer (571.4 / 148.7 before). The
  deferred PrimeNG toast chunk (51.0 kB raw, docs/PERF.md) no longer loads on any screen.
- **Rejected:** keeping the stack deferred (a live region created with its first message is often not announced);
  CDK `LiveAnnouncer` alone (one shared, visually hidden element with politeness switched per message; the brief asks for
  status and alert regions in the shell, and the toast must be seen and closed as well as heard).

**D-745 — Two live regions that are always in the page, and the toasts live inside them.**
- **The regions:**
  - errors go in `role="alert"` (named "Errors");
  - everything else goes in `role="status" aria-live="polite"` (named "Notifications").

  Both carry `aria-atomic="false"`, so a new toast is read on its own, not with the ones already showing. Both are
  rendered while empty and never hidden with `display: none`; a region outside the accessibility tree does not announce.
  The end-to-end suite finds toasts by role and name, through `notifications(page)` in `e2e/support.ts`.
- **Outside the shell, so a modal never silences them.** While a modal is open, CDK Dialog (LIB-2) sets `aria-hidden` on
  every child of `<body>` except its overlay container, and keeps it through the dialog's 150 ms fade-out (in
  `_hideNonDialogContentFromAssistiveTechnology`). A toast inside the shell would therefore be silent exactly when a dialog
  saves and closes. CDK skips a child of `<body>` that carries `aria-live` (the rule its own LiveAnnouncer relies on), so
  the stack is a child of `<body>` whose host says `aria-live="off"`: true of the wrapper, whose two regions declare their
  own politeness (the alert region explicitly `assertive`). `toast.spec.ts` opens an `lx-dialog`, checks that the page beside
  it is hidden and the stack is not, then saves: the dialog closes and toasts at once, and both regions take their
  messages while it fades out. In the end-to-end suite `notifications(page)`
  is a role query, which Playwright does not match inside `aria-hidden`, so every toast assertion also proves the region was
  exposed.
  Rejected: inside CDK's overlay container (the container is a stacking context at `z-index` 1000, under PrimeNG's
  overlays at 1100 and up until LIB-12); `popover` on the host (the other attribute CDK skips, but it makes the stack a
  top-layer popover with behaviour of its own).
- **The close button** ("Dismiss", a 14 px phosphorX hidden from assistive technology) is inside the toast.
  - A screen reader may read its name after the message. That is accepted.
  - The alternative, visually hidden mirror regions with the visible toasts outside them, would put every message in
    the page twice for anyone reading in browse mode.
- **Holding:** pointing at the stack or putting focus in it holds every toast's clock. When the last toast goes, the
  stack forgets the pointer and focus it held, because a removed element sends no `pointerleave`. So the next message
  counts down even if the pointer has not moved.
- **Closing:**
  - the toast's button is disabled while it fades;
  - if the button had focus, focus moves first: to the next toast's button, or after the last toast back to where it
    was before entering the stack, or to the page title if that element has gone.
- **Rejected:** PrimeNG's arrangement (`role="alert" aria-live="assertive"` on every toast, so successes interrupted
  speech, and a decision in Review was heard twice; see D-088); one region whose politeness switches with the message
  (screen readers apply a changed `aria-live` unevenly).

**D-746 — The toast looks as it did, with three deliberate changes.** Unchanged:
- 300 px wide (PrimeNG's own `.p-toast` rule, 18.75rem, overrode the 22rem token), 20 px from the bottom right at
  every width;
- surface, the overlay elevation and the 8 px overlay radius;
- 12 px 16 px padding;
- the summary in 13/20 600 (`missing` for an error) over the detail in 13/20 `ink-2`;
- a 24 px close button 4 px from the top right corner;
- a 150 ms fade with a 4 px rise on entry.

The three changes, each to meet DESIGN.md:
1. Toasts stack as a column with 8 px between them. PrimeNG 22 piles them into a collapsed, scaled deck, which is cards
   behind cards.
2. The close button has the 6 px control radius and an `ink-2` icon, instead of a circle in `ink`. Full circles are for
   status dots and avatars only.
3. The text keeps 36 px clear on the right, so a long summary never runs under the close button.

Under 640 px the stack still lies over the tab bar, as before. Moving it 16 px above the bar was tried and rejected:
on Review at 400 px it then covered Accept, Request and Gap for 4 s after every decision, which is worse than covering
the tab bar.

A toast leaves with a 150 ms fade. The stack is above dialogs (`z-index` 2000, as PrimeNG's was) and never prints.

**D-747 — WCAG 2.2.1 (timing): what each toast leaves on the screen.** DESIGN.md asks that the result of a long
operation also be visible on the screen it concerns, so that a 4 s toast is not the only record. Of the 14 call sites, these
show their result on the page as well:
- Review (the row's mark and the progress; the seal when signed);
- Changes (the row reads Handled);
- Requests (the row moves to answered);
- People (the role in the row);
- Program setup (each step's table, and the readiness step's run status);
- Rules (version status, the extraction states, the requirement list);
- Rule sources and Academic sources (the row's check or sync state; added sources appear as rows);
- the evidence report (PDF and package arrive as downloads; failures are an inline message).

These do not, and are left for their screen items as the brief asks:
1. `core/assessment-runner.ts` ("Assessment failed", "Assessment not started"): an assessment started from the overview
   or the command palette reports failure only in a toast. The overview has no inline error for it, and from the palette
   the person may be on any screen. Success is visible on the overview (the figures change) but not elsewhere.
2. The "could not be copied" toasts in Register, Audit trail, the report check dialog and Rule sources. The advice
   ("Select it in the evidence report instead") exists only in the toast. These are not long operations, but they are
   errors that disappear.
3. `screens/setup/setup.ts` ("Password set. Sign in."): the sign-in screen it opens says nothing about the new password.

Several screens also put the same sentence in a visually hidden `data-testid="message"` region and in a toast (D-088, D-529,
and the Program setup notices), so a screen reader hears it twice. That predates this item and is unchanged.
