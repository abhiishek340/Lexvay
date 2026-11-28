### AC-2c — Export provenance and academic source health in the API (D-679 to D-684)

Work item AC-2c in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-679 — An export reference names the sync that created it; an old row stays null.** V034 adds `external_ref.academic_sync_id`, a
nullable foreign key to `academic_sync`. Every reference written from now on carries it (`SyncRefs` is given the sync's id and
`ExternalRefRepository.insertRef` writes it). The sync's own row is written last in the transaction, after the records it
describes, so the key is `DEFERRABLE INITIALLY DEFERRED` and is checked at commit. A sync that fails rolls everything back and
leaves no reference to itself (the failure report is a separate row with its own id). Nothing is backfilled: audit entries and
timestamps could only guess which export made a record, so a reference from before V034 keeps a null sync, and its origin is the
source with no export. The table stays append-only (the immutability trigger is untouched; adding a column is DDL).

**D-680 — `AcademicSourceHealth` is computed in Java when a source is read.** `CURRENT`, `NOT_SYNCED`, `STALE`, `FAILING`, from
`AcademicSourceHealth.of(Facts(consecutiveFailures, lastSuccessAt, scheduleMinutes), now)`, never stored. The first that applies:
any failure since the last success is FAILING; no successful sync is NOT_SYNCED (FIX-11's rule: health describes what has been read,
never how long the source has existed); a last success older than twice the schedule is STALE; otherwise CURRENT. One failure is
enough, unlike `SourceHealth`'s three: a sync is recorded as failed only after the job gave up (D-603), so a failure is never a
passing glitch. This is the rule UX-2 drafted in the browser (D-672), moved to the server; pausing a source does not enter it. The
value is `health.status` on every `AcademicSource` the API returns (`GET /academic-sources`, create, update), beside the facts it
is computed from, so the frontend reads one field and the function that derived it can go. `AcademicSourceRepository` takes the
application `Clock` and computes it in the row mapper, so no caller can forget it.

**D-681 — The origin is read in the statement of each view.** `program.Origin { sourceId, sourceLabel, exportId | null }` is carried as
`origin` (null for a record a person created) by `GET /programs`, `/programs/{id}`, `/programs/{id}/courses`,
`/programs/{id}/documents` and `/documents/{id}`. `Origin.join` is a `LEFT JOIN LATERAL` of the first reference to the record
(lowest `seq`), joined to its source for the label and to its sync for the export id, exactly as `Withdrawal.join` is for tombstones,
so a list is still one statement however many records it holds. `external_ref_entity_idx (tenant_id, kind, entity_id, seq)` (V034)
serves it; the unique index of V029 starts with the source and cannot. The single document view used to ask the tombstone in a
statement of its own; `DocumentRepository.provenance` now reads the withdrawal and the origin together, in one statement.

**D-682 — The sync id is chosen before the export is applied.** `SyncAcademicSourceHandler` generates the id, passes it down to
`ExportApplier` and `SyncRefs`, and `AcademicSyncRepository.insert` takes it instead of returning one. An export that is already the
checkpoint writes no reference and no report, as before.

**D-683 — Tests and what is left out.** `AcademicSourceHealthTest` (the health table, including the boundary at exactly twice the
schedule); `ExportProvenanceTest` (the origin on each of the five views from two exports, every reference naming its sync and the
right export, a failed sync leaving no reference, a person's record with no origin, a reference without a sync reading as the source
alone with a null export, the statement count of the four list views unchanged by a second export, the health seen through the API:
NOT_SYNCED, CURRENT, FAILING); `IndexUsageTest` shows `external_ref_entity_idx` chosen on the perf seed, which now gives every
program, course and document a reference. Not done: a way to read which records a sync created from the sync's own report (the
report still lists counts and ids, never records).

**D-684 — The frontend part follows UX-2; and one test on main was repaired.** Items 3 and 4 of the spec on the frontend (replace
UX-2's `academicSourceHealth` with `health.status`, and the "From <source label>, export <id>" line in setup with its end-to-end
check) depend on UX-2, which had not merged when this item's backend was done. The API fields they need are in place and named as
UX-2 drafted them (`CURRENT`, `NOT_SYNCED`, `STALE`, `FAILING`). Separately, `ExportedAssessmentTest.aSignedDeterminationIsUnchangedByEveryKindOfWithdrawal`
failed on main after AC-1b merged: withdrawing pathway group G1 retires it (D-655), and AC-1b reopens the program's signed
determinations when a group changes, so the status moved to REOPENED. The test now withdraws the course, document and program,
shows the determination unchanged, then withdraws the group and shows that only the status moved (rule 6: what the determination
names is untouched). The behaviour is AC-1b's and was not changed here.
