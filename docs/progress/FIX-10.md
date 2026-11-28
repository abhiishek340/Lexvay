## FIX-10 — "New rule version" dialog closes mid-fill

Branch `fix-rule-version-dialog`, decisions D-651 to D-653 in `docs/decisions/FIX-10.md`. No migration. Branched from
`origin/main` at 5ff2a3a; merged `origin/main` (ceb8e33) before the work, a fast-forward.

### Spec points
1. **Cause** (D-651). The Effective date picker marks Escape as handled but lets it travel on; PrimeNG's `Dialog` closes on
   an Escape at the document unless a layer above its own exists, and the calendar panel gets its layer only after the next
   render. Escape pressed before that (25 ms after the last typed character in `fillVersion`) closes the dialog and drops the
   form. Reproduced on the old code: 2 of 18 runs of `rules.spec.ts:171` failed in the fill with ten CPU hogs (the traces end
   at `press Escape`, then no dialog); a probe that focuses the field and sends Escape in one task logged no panel in the
   DOM and `dialog visible after 500 ms: false`; the same probe on the fixed code logged `true`. With the panel drawn the
   panel's layer is 2108 against the dialog's 1102 and the dialog stays (20 of 20 under 40 hogs).
2. **Fix** (D-651). The picker has `(keydown.escape)` that stops a key the picker already took. Escape in other fields still
   closes the dialog. A product defect: a person on a slow machine lost a half-filled form.
3. **Test** (D-652). `new-rule-version.spec.ts`: Escape in the date field before the calendar exists leaves the dialog open
   (fails on the old code with `expected false to be true`); Escape in the Label field still closes it.
4. **Proof under load** (D-653). Later repetitions of the old code did not fail again (20 of 20 with ten and with forty
   hogs; CDP throttling at 1, 4 and 8), so the race is shown by its cause and the unit test. After the fix: the fill steps
   of `fillVersion` 20 of 20 with forty CPU hogs, and the whole of `rules.spec.ts` 6 of 6 with forty hogs. The real test
   cannot use `--repeat-each` (its second pass gets 409, same content), so a non-submitting copy of the fill steps was
   repeated; it is not committed.

### Evidence
`LEXVAY_E2E_SLOT=8 make test` exit 0: backend 1608 tests, 0 failures, 0 errors; frontend unit 413 passed (49 files);
end to end 56 passed, 8 skipped.
