### AC-2d — A withdrawal reopens the signed determinations that cite it (D-688 to D-693)

Work item AC-2d in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-688 — The sync reopens through the change path, after its own row exists.** `WithdrawalApplier` already wrote a tombstone
for every withdrawn id; it now also keeps, on the `SyncRun`, each withdrawn course and document (`WithdrawnRecord`: kind, the
Lexvay record, the institution's id). `ExportApplier.apply` returns them with the report, and `SyncAcademicSourceHandler` calls
`ChangeService.onWithdrawn(syncId, exportId, records)` right after it inserts the sync's `academic_sync` row and before the
checkpoint moves. The call is in the job's transaction, which is the transaction of the tombstones, so an export is applied entirely
or not at all (D-603) and a failure of the reopening rolls the tombstones back. It runs after the row of the sync because the event
names it (D-690), and `academic_sync` is only written once the report is complete. `ChangeService` is the one place that reopens
for a change: the new method is beside `onCourseVersionAdded` and `onPathwayGroupChanged`, makes the same
`UPDATE determination SET status = 'REOPENED' ... RETURNING`, and audits `DETERMINATION_REOPENED` with the event id and
`CHANGE_EVENT_CREATED` as they do. Nothing parallel was written.

One statement finds and reopens (`ChangeService.REOPEN_CITING_WITHDRAWN`): the withdrawn records are passed as two arrays
(kind, external id) and unnested; a withdrawn document is itself, a withdrawn course is the documents of its course
versions (a course tombstone names the course, D-656); then evidence span, mapping, requirement and determination. A mapping belongs
to a determination when it is in the determination's assessment, for its jurisdiction, under its rule version (a determination
signs one rule version of one jurisdiction), and the latest review event of the mapping (`MappingRepository.LATEST_EVENT`, the
fragment the signing gate uses) is `ACCEPTED`. A data-modifying CTE does the update of the determinations it found and the outer
select returns, for each reopened determination, its program and the ids it cited, so the event can name them without a second
read. Every join uses an index that exists (the tombstone's unique key, `external_ref`'s unique key, `course_version_course_idx`,
`document_course_version_idx`, `evidence_span_document_idx`, `mapping_evidence_span_idx`, the requirement key,
`review_event_mapping_idx`); the determinations of one tenant are few and are reached by the tenant index of row-level security.
The statement takes the sync's tombstones by their kind and external id under the sync's source, and reaches the documents through
`Withdrawal.SAME_RECORD` (D-692), so it is not limited to the row a tombstone names.

**D-689 — What is not reopened, and when there is no event.** A signed determination is reopened only when an accepted mapping of
it cites a withdrawn record. Not reopened: a determination whose evidence cites nothing withdrawn; one whose cited evidence was
a finding a person did not accept (`GAP_CONFIRMED`, `EVIDENCE_REQUESTED`: what is signed does not rest on that quote as
evidence, and the gap stays confirmed); a withdrawal of a record that no mapping cites, such as a course or a document of
another catalog year that no determination cites (the test withdraws two courses and a document, none cited: nothing moves, no
event, the tombstones stand). A program none of whose signed determinations is reopened gets **no event**, whatever the sync
withdrew: an event whose list of reopened determinations is empty is only noise on the Changes screen, and the tombstone, the
sync report and the views of AC-2b are the record of the withdrawal. Two limits, stated rather than hidden:
- A determination that the same sync already reopened for another change (withdrawing a pathway group retires it, a pathway change,
  D-667) is no longer `SIGNED`, so the withdrawal does not reopen it a second time and makes no event for it. The pathway event is open,
  and its re-run is the same action (D-691), so the person's work is the same.
- A program that has been withdrawn is not excluded: its determinations are reopened like any other, and the re-run then says
  "Withdrawn by export" (409) from `AssessmentService.start`, which is the truth.

**D-690 — The event: kind `WITHDRAWAL`, one per sync and program.** V036 adds `WITHDRAWAL` to the kind CHECK and three columns of
`change_event`: `export_id`, `academic_sync_id` (a foreign key to the sync that wrote the tombstones) and `withdrawn_ids text[]`
(the institution's ids of the courses and documents the program's reopened determinations cited, sorted, not every id the export
withdrew: those are in the sync's report). Two CHECKs keep it whole: the columns are set exactly for this kind, and all three are set
together with at least one id. `old_id` and `new_id` are both the id of the program, as both are the group's for a pathway event
(D-667). The table is append-only as before: V003's trigger lets only `status` change and forbids delete. The view adds `exportId`
and `withdrawnRecords`, the codes and file names the Changes sentence reads: derived in the same statement from the tombstones of the
sync's source (`academic_tombstone`'s unique key, source, kind and external id) joined to the course or document, so the event stores
no copy of a code or a name that a record could not change. The program is the event's `programId`/`programName` (joined by `new_id`),
the reopened determinations are found as for a pathway event, through the `DETERMINATION_REOPENED` entries that carry the event's id.
`AFFECTS_PROGRAM` gains the kind, so the work queue's `CHANGES_OPEN` and the program's open changes include it.

Audit: actor System (a sync has no signed-in user). `DETERMINATION_REOPENED` per determination, entity
`determination`, with `changeEventId` and the reason "Withdrawn by the academic export <id>". `CHANGE_EVENT_CREATED`, entity
`change_event`, with `kind=WITHDRAWAL`, `oldId`, `newId` and `programId` (the program), `exportId`, `syncId`, `withdrawnIds`,
`reopenedDeterminations` and `staleMappings` (0: nothing is marked stale, the re-run assesses afresh). No endpoint is added, so
`Rule9_AuditCoverageTest` keeps its list; the entries are asserted in `WithdrawalReopensTest`, and the existing re-run endpoint's
entry carries the new kind. The Audit screen reads "<actor> recorded a withdrawal, reopening n signed determinations" and
"<actor> re-ran the assessment for a withdrawal"; before the change a `WITHDRAWAL` entry would have read "a new rule version".

**D-691 — Re-running a withdrawal assesses the program again.** As for a pathway change (D-668): `POST /change-events/{id}/rerun`
starts an assessment of the program through `AssessmentService.start`, closes the event and audits `CHANGE_RERUN_REQUESTED` with
`kind=WITHDRAWAL`; the one private step is now `assessAgain` for both kinds. The spec says that "AC-2b's carry-over rule then
downgrades withdrawn evidence"; the re-run of a pathway change, which this one follows, carries nothing, so it is the assessment's
own AC-2b reads that do it: a withdrawn document is not offered to the model (the requirement it backed has no evidence) and
evidence of a withdrawn course is `AMBIGUOUS` with "Downgraded to ambiguous: Cites COUN 650, withdrawn by export <id>."
(D-656, D-657, D-660). The new mappings are undecided, so the determination stays reopened until a person decides them and a signer
signs again, naming the versions then. The old determination is never changed except its status (rule 6).

**D-692 — A withdrawal withdraws every version of the institution's record (correction to AC-2b, D-656).** This corrects AC-2b.
D-656 asked "is this entity withdrawn?" by the entity a tombstone names, and a tombstone names the newest row of the id it
withdraws (`SyncRefs.withdraw`). A document has a row for every version the institution gave it, so after a withdrawal the older
versions stayed searchable (D-656), were carried by a re-run (D-660) and, in the first form of this item, were not looked for by the
reopening, which let a withdrawn document's text stand as EVIDENCE_FOUND. The rule is now one: **a record is withdrawn when a
tombstone exists for the source, kind and external id of any of its `external_ref` rows, whichever row the tombstone names.** It is
`Withdrawal.SAME_RECORD` (`external_ref wr JOIN academic_tombstone wt` on source, kind and external id) with the builders
`Withdrawal.join`, `exists`, `exportId` and `json`, and every read is made from it: the views of programs, courses and documents, the
passage search (candidate pages and the BM25 statistics), `DocumentRepository.findByCourseVersion`, the pathway statement's members, the
carry-over of a re-run (`MappingRepository.SELECT_CARRYABLE`) and the reopening here. No read has its own copy. The statements are the
same statements: each question is still a lateral join or a sub-select inside the statement that already read the record, so no
count changes (`ExportedAssessmentTest.aWithdrawalAddsNoStatementToWhatAnAssessmentReads`, the re-run statement comparison of
`WithdrawnEvidenceRerunTest`). Courses have the shape the other way round: a course has one row, and its versions are rows of
`course_version` under it, so a tombstone of the course already withdraws every version, and the reopening and the
carry-over reach a document of an older course version through `cv.course_id` (the test adds a newer course version beside the one the
cited document belongs to). V036 drops `academic_tombstone_entity_idx` (V031): nothing asks for a tombstone by the entity it names any
more; the reads use `external_ref_entity_idx` (V034, by the record's own id) and the tombstone's unique key (source, kind, external
id), and `IndexUsageTest` shows both chosen for the lookup. Tests that wrote a tombstone by hand now write the ref it belongs to, as a sync does.
The safeguards key of EV-3 (`eval/keys/safeguards.yml`) has the scenario `withdrawn-older-version` (D-705's format, D-702's
services only): the institution gives the COUN 605 syllabus a second version (the new step `newVersion`, an export that lists a later file
under the same id), withdraws it, and the ethics requirement, whose only evidence is the first version, is `EVIDENCE_MISSING` and
CRITICAL, with the COUN 610 control found. With the old rule the lab answers it as found and the run fails (checked by taking the rule
out). EV-3's D-707 note 4 asked whether AC-2d changes the label of `withdrawn-after-acceptance`: it does not. That scenario has no signed
determination, so the reopening finds nothing, and the re-run's carry-over reads the same one-version records as before; the lab still
answers `AMBIGUOUS`. `ChangeEventView.withdrawnRecords` still reads the code or file name from the row the tombstone names (the newest version's file name).

**D-693 — Cost, screen and tests.** A sync that withdraws no course and no document makes no statement for this item
(`onWithdrawn` returns before the first). A sync that withdraws a course or a document makes exactly one statement to look, however
many records, and then one insert and the audit entries per program it reopens for; the test measures it against a plain `SELECT 1`
in a tenant with no signed determination. This is the one difference from the spec's "unchanged for a sync with no signed
determinations": nothing in memory says a tenant has none, so a sync that withdraws a course asks once. The Changes screen
(`change-kind.ts`, `change-row.ts`) has "Withdrawal" with the action "Re-run assessment" and the sentence
"<program>: <codes or file names> withdrawn by export <id>"; the work queue names the kind "Withdrawals". No other frontend file
changes (UX-2 owns the academic sources screen). Tests: `WithdrawalReopensTest` (document and course through a delta export,
the event and its columns, the audit entries, uncited withdrawals, a confirmed gap, two withdrawals in one sync, two programs in one
sync, the re-run of each kind, the statement count, an older version of a document that is withdrawn, another tenant, append-only and the constraints); `WithdrawnEvidenceRerunTest` (an older version of a withdrawn document is not carried), `ExportedAssessmentTest`
(unchanged assertions; its fixtures moved to `AbstractExportedProgramTest` so both tests share them); `change-row.spec.ts`,
`audit-sentence.spec.ts`, `work-queue.spec.ts`. `SafeguardsKeyTest` and `AnswerKeysTest` (the eighth scenario), `IndexUsageTest` (the withdrawal lookup uses `external_ref_entity_idx` and the tombstone key). Not done: a screen for a withdrawn record on the program or course pages (AC-2b, D-659,
still has none) and a way to reinstate a withdrawn record (D-604).
