# FIX-10 — "New rule version" dialog closes mid-fill (D-651 to D-653)

**D-651 — An Escape that the date picker takes must not reach the dialog.** `rules.spec.ts:171` (and `:236`, which needs the
version it creates) failed intermittently: partway through `fillVersion` the character count or the "Supersedes" combobox
was not found because the "New rule version" dialog was gone (2 of 18 runs of the real test with ten CPU hogs; the other
runs that did not pass failed only on the server's 409 for the repeated content, after the fill had finished). The traces of
both failures end the same way: `pressSequentially('2027-01-01')` and `press('Escape')` on the Effective date field 25 ms
apart, then the next step finds no dialog. The cause is a race between PrimeNG's `DatePicker` and PrimeNG's `Dialog`.
Focusing the date field sets the picker's `overlayVisible` at once, but the calendar panel is drawn, appended to the body and
given its layer (`z-index`, set in `onOverlayBeforeEnter`) only after the next render. The picker's own Escape handler
closes the calendar and marks the key handled (`preventDefault`) but lets it travel on. The dialog listens for Escape on the
document (`closeOnEscape`) and closes itself unless the layer on top is not its own (`ZIndexUtils.getCurrent()` against its
container's `z-index`). With the calendar drawn, the panel's layer is above the dialog's (probe: panel 2108, dialog 1102, in
20 of 20 runs under 40 CPU hogs) and the dialog stays; with the calendar not yet drawn, nothing is above the dialog and the
same key closes it. Probe, run on the old code: focus on the field and an Escape keydown in the same task logged
`overlay: false` (no panel in the DOM) at the key and `dialog visible after 500 ms: false`; the same probe on the fixed code
logged `true`. A person who presses Escape to dismiss a calendar they have just opened, on a slow machine or with fast
fingers, loses everything they entered, so the product is at fault and the fix is in the product, not in the test.
The fix is one handler: `(keydown.escape)` on the picker stops the key when the picker has already taken it
(`event.defaultPrevented`), so the key never reaches the dialog's listener and does not depend on whether a layer exists
yet. An Escape in any other field still closes the dialog, as before. `Select` needs nothing: it already stops propagation
of the Escape it takes. Rejected: waiting for the calendar before pressing Escape in the test (it would hide the defect and
leave the user's loss); `closeOnEscape=false` with an own document listener (a second Escape mechanism that must repeat the
dialog's layering rules); the Rules screen's `UnsavedChanges` guard (it tracks the requirement list editor, not this form,
and asking before closing would still close the dialog on a key that was meant for the calendar); any timeout or retry.

**D-652 — The deterministic test is a unit test of the dialog.** `new-rule-version.spec.ts` renders `NewRuleVersionDialog`,
opens it, focuses the date field and dispatches Escape in the same task, so the calendar cannot exist, then asserts the
dialog is still open. It fails on the old code (`expected false to be true`) and passes with the fix. A second test asserts
that Escape in a field without an overlay (Label) still closes the dialog. A unit test is used instead of an end-to-end one
because the dialog's leave animation keeps it visible for a while after it has closed, so an end-to-end assertion that the
dialog is "still visible" passes on the old code unless it waits for the animation's end, which is a timing guess; the unit
test reads the dialog's `visible` signal, which the closing key sets synchronously. `rules.spec.ts` is unchanged: its fast
Escape after typing now exercises the fixed path on every run.

**D-653 — A flake with a race of a few milliseconds is proved by its cause, then by repetition.** The race window is the
time between the key and the next render, so it opens or closes with machine load that cannot be reproduced on demand: in
later runs the old code passed 20 of 20 even with 40 CPU hogs and with CDP CPU throttling at rates 1, 4 and 8, because the
calendar was drawn before the key. The cause is therefore shown directly (the synchronous probe and the unit test above),
and the repetition (the fill steps of `fillVersion` repeated 20 times with 40 CPU hogs, and then the whole of
`rules.spec.ts`) shows that the fix does not break the path that was failing. `--repeat-each` cannot be used on the real
test itself, because its second pass enters the same rule text and the server answers 409 ("A document with the same content
was already uploaded"); the repetition therefore ran a copy of the fill steps that does not submit.
