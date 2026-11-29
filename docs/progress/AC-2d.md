## AC-2d — A withdrawal reopens the signed determinations that cite it

Work item AC-2d in `docs/ROADMAP.md`; decisions D-688 to D-693 in `docs/decisions/AC-2d.md`. Branch `ac-withdrawal-reopens`,
migration V036 (V034 is AC-2c's, V035 JOB-1's). Folded into `PROGRESS.md` by the orchestrator when the item merges.

## Plan

A sync that withdraws a course or a document reopens, through `ChangeService`, the signed determinations whose accepted evidence
cites it, with one `WITHDRAWAL` change event per sync and program, the audit entries of the other change kinds, and a re-run that
assesses the program again. Nothing is reopened for what no accepted mapping cites.

## Built

- **V036**: `WITHDRAWAL` in the `change_event` kind CHECK; columns `export_id`, `academic_sync_id` (foreign key) and `withdrawn_ids text[]`;
  two CHECKs that set them exactly for this kind and together. The table stays append-only (only `status` changes).
- **Sync**: `WithdrawalApplier` keeps each withdrawn course and document on the `SyncRun` (`WithdrawnRecord`); `ExportApplier.apply` returns
  them with the report; `SyncAcademicSourceHandler` calls `ChangeService.onWithdrawn` after it inserts the sync's row, in the sync's
  transaction.
- **Reopening**: `ChangeService.onWithdrawn`, one statement that finds the signed determinations with an accepted mapping whose evidence cites a
  withdrawn document (or a document of a withdrawn course's versions) and reopens them; one `insertWithdrawal` per program; audit
  `DETERMINATION_REOPENED` per determination and `CHANGE_EVENT_CREATED` with `kind=WITHDRAWAL`.
- **Re-run**: `POST /change-events/{id}/rerun` for a `WITHDRAWAL` event assesses the program again and closes the event (`assessAgain`, shared
  with the pathway kind).
- **View**: `exportId` and `withdrawnRecords` on the change event view; the work queue's open changes include the kind (`AFFECTS_PROGRAM`).
- **Frontend**: "Withdrawal" in `change-kind.ts`, the sentence "<program>: <codes or file names> withdrawn by export <id>" in `change-row.ts`,
  the model, the work queue's change detail and the two audit sentences.
- **Every version withdrawn (D-692, a correction to AC-2b)**: one rule, `Withdrawal.SAME_RECORD`, resolves "withdrawn" through `external_ref`, so
  the older versions of a document are withdrawn with the newest. The passage search, views, `findByCourseVersion`, the pathway members, the
  re-run's carry-over and the reopening are all built from it; V036 drops `academic_tombstone_entity_idx`.
- **Docs**: the AC-2b with AC-1b follow-up is removed from `docs/ROADMAP.md`.

## Tests added or changed

`WithdrawalReopensTest` (11: a document, a course, uncited withdrawals, a confirmed gap, two withdrawals in one sync, two programs in
one sync, the re-run for a document and for a course, the statement count, another tenant and append-only, the constraints);
`AbstractExportedProgramTest` (the fixtures of `ExportedAssessmentTest`, moved so both share them); frontend `change-row.spec.ts`,
`audit-sentence.spec.ts`, `work-queue.spec.ts`.

## Test results

After merging main (EV-3, UX-3 and JOB-1 in): `make backend-test`: 2102 tests, 0 failures, BUILD SUCCESS (exit 0). `make eval-lab`: RESULT pass
(exit 0); the safeguards key, now with the scenario `withdrawn-older-version`, scores severe false assurance 0 / 17 (0.0 %, Wilson
[0.0 %, 18.4 %]). `LEXVAY_E2E_SLOT=8 make e2e`: 73 passed (exit 0). `make frontend-test` passed (491 tests) before the last merge. The index-usage
(`IndexUsageTest`) and endpoint-latency perf tests passed after the all-versions change (exit 0). Earlier end-to-end runs stopped once each at
`people.spec.ts:110` (the machine slept for over an hour mid-test) and `sources.spec.ts:188` (axe, open select list), unrelated to this item
and green on the next run.

## Deferred

- A screen for the withdrawal on the program and course pages, and a way to reinstate a withdrawn record (AC-2b, D-659 and D-604).
