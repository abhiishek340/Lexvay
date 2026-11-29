## LIB-3 — Toast

Branch `lib-3-toast`, frontend only, no migration, decisions D-744 to D-747 in `docs/decisions/LIB-3.md`. Folded into
`PROGRESS.md` by the orchestrator when the item merges.

## Built

- **`frontend/src/app/ui/toast/toasts.ts`**: the `Toasts` service (D-744).
  - `add({ severity, summary, detail })` in MessageService's shape.
  - `dismiss`, `pause` and `resume`.
  - 4 s per toast, counted only while not held, then a 150 ms fade, which is skipped under reduced motion.
- **`frontend/src/app/ui/toast/toast.ts`**: `lx-toast`, the stack at the bottom right (D-745, D-746).
  - Two live regions are always in the page: `role="alert"` "Errors" and polite `role="status"` "Notifications".
  - The stack is held while pointed at or focused.
  - The close button ("Dismiss") hands focus to the next toast, or back to where focus came from.
  - It never prints.
- **Mounted beside the app:** `provideToastStack()` appends the stack to `<body>` at start-up, outside the shell, so a
  CDK modal's `aria-hidden` never covers it (its host carries `aria-live="off"`, which CDK skips). The shell's
  `@defer (on idle) { <lx-shell-toast /> }` is gone.
  `shell/shell-toast.ts`, its PrimeNG token set and the `MessageService` provider are deleted.
- **Sweep:** all 14 files that injected `MessageService` (`core/assessment-runner.ts` and 13 screens) now inject
  `Toasts`. Their `add()` calls are unchanged. The rules `Notice` type drops `'warn'`, which nothing sent.
- **Icons:** phosphorX moves from `PROGRAM_SETUP_ICONS` to `SHELL_ICONS`, regenerated with `scripts/shell-icons.mjs`.
  LIB-2's `lx-dialog` and `lx-sheet` no longer register their own copy (`CLOSE_ICONS` is gone): their close button
  takes it from the shell set, as `theme/icons.spec.ts` requires once an icon is a shell icon.
- **Styles:** `.p-toast-message` leaves the overlay animation list in `styles.css`, and the print rule for `.p-toast` is
  gone (the stack hides itself in print).

## Tests

- `ui/toast/toast.spec.ts` (9 tests, fake timers) covers:
  - both regions present and named before any message, and their politeness;
  - announcement: successes and info in the status region, errors in the alert region, summary then detail, words
    only;
  - timing: 4 s, then the 150 ms fade, and none under reduced motion;
  - pause on pointer and on focus, then running on with the time left;
  - close from the button, with focus moving to the next toast and then back where it came from;
  - recovery once a held stack empties;
  - mounted by `provideToastStack()` under `<body>`: with an `lx-dialog` open the page beside it is `aria-hidden` and
    the stack is not; Save closes the dialog and toasts at once, and both regions take their messages while the dialog
    fades out (it fails if the host loses `aria-live`).
- End-to-end:
  - the 11 `.p-toast` selectors in 7 specs became `notifications(page)` (`e2e/support.ts`), which is
    `getByRole('status', { name: 'Notifications' })`;
  - `register.spec.ts` keeps a toast past 4 s with focus in it, runs axe on it in both themes, closes it with Enter, and
    checks that focus returns to "Copy versions hash";
  - `screens.spec.ts` gains "LIB-3: a toast over the audit trail at 1440 and 400 px" (`docs/screens/lib-3/`).
- `theme/icons.spec.ts` no longer lists `shell/shell-toast.ts`.

## Screenshots

- **Method.** The screenshot suite (`LEXVAY_SCREENSHOTS=1 LEXVAY_E2E_SLOT=5 make e2e`) was run twice:
  - before: on `main` with only the new toast screenshot test added (exit 0, 83 passed);
  - after: on this branch (exit 0, 84 passed).

  The PNGs were decoded and compared pixel by pixel.
- **The toast over the audit trail** (`docs/screens/lib-3/`, light and dark, 1440 and 400 px):
  - the card has the same box (300 x 64 px, 20 px from the corner), the same text in the same place, and the same
    surface and shadow;
  - inside the card, the only pixels that differ are the close button's: the 6 px radius and an `ink-2` icon instead
    of `ink` (D-746);
  - at 400 px the card's text area is identical to the pixel.
- **Toasts caught by other screenshots**, such as Program setup after adding courses: these show the new column
  instead of PrimeNG's collapsed deck when several toasts are up (D-746). Which toasts are on screen depends on timing,
  so these differ from run to run.
- **Everything else** that differs between the two runs is per-run text (times, hashes) or timing.
- **Rejected placement.** An intermediate version moved the stack 16 px above the 400 px tab bar. The screenshots
  showed it covering Review's Accept, Request and Gap, so it was reverted (D-746).
- **Flaky runs.** Two earlier full runs of this branch each failed a different PrimeNG overlay test by timeout:
  - People's person menu right after Escape;
  - the evidence drawer's document Select.

  Both pass in isolation and in the three later full runs, and the toast plays no part in either flow. Their PrimeNG
  overlays are replaced in later LIB items.

## WCAG 2.2.1 check of the call sites (D-747, not fixed here)

These leave their result only in the toast:
- `core/assessment-runner.ts`: "Assessment failed" and "Assessment not started", from the overview and the command
  palette.
- the "could not be copied" errors in Register, Audit trail, the report check dialog and Rule sources;
- `screens/setup/setup.ts`: "Password set. Sign in."

Every other call site also shows its result on its screen.

## Not done

- The three gaps above belong to their screen items.
- Several screens still put the same sentence in a hidden live region and in a toast, so a screen reader hears it twice
  (D-088, D-529).
