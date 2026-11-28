### AC-2b — Assess exported programs safely: target states and withdrawals (D-654 to D-660)

Work item AC-2b in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-654 — A program gets a target state from an administrator, add-only.** `POST /programs/{id}/jurisdictions` with
`{ "jurisdiction": "UT" }` (ADMIN) adds one target state to any program, exported or not, through `ProgramRepository.insertJurisdiction`
(the insert `ProgramService.create` uses). It answers 201 with the program, 409 when the state is already a target, 404 for an
unknown code or program, 400 for a code that is not two capital letters, and is audited `PROGRAM_JURISDICTION_ADDED` (code and
name). There is no removal: taking a state away needs a versioned membership, and a determination signed for the state names
it (rule 6). A program from an export is therefore assessable once an administrator has named where its graduates seek a
licence, which the institution's export does not say (D-599). This closes the first half of the gap AC-2 reported.

**D-655 — A withdrawn pathway group is retired when the tombstone is written.** AC-2 did not retire it. `WithdrawalApplier` now
writes the tombstone and, for a pathway group, retires the group through `PathwayService.retire`, the path of a person's action,
with the reason "Withdrawn by the academic export <exportId>" (audited `PATHWAY_GROUP_RETIRED`, actor System). A group a person
had already retired is left as it is: there is nothing to retire twice, and the tombstone is still written. The group stays on
record (rule 5), and the pathway no longer holds it. A group the export replaces is unchanged (AC-2 retires and adds it).

**D-656 — Withdrawals ride the statements that already read the record.** The spec reads the program's withdrawn ids with one
query in the assessment's transaction. Each kind is read by the statement that already reads that kind, as a join or a
sub-select on `academic_tombstone_entity_idx (tenant_id, kind, entity_id)` (V030), so an assessment makes no statement it did
not make before (`ExportedAssessmentTest.aWithdrawalAddsNoStatementToWhatAnAssessmentReads` counts them), and the pathway
view, the coverage matrix and the evaluation lab, which read the same statements, see withdrawals without a second path. Where:
the PROGRAM tombstone is a lateral join of the program statement, and `AssessmentService.start` refuses with 409 "Withdrawn by
export <exportId> on <date>" (assessments and signed determinations of the program are untouched, rule 6). A DOCUMENT tombstone
is a `NOT EXISTS` of the passage search, both in the candidate pages and in the statistics BM25 ranks them by, so a withdrawn
document's pages are never offered to the model; the same statement serves the reviewer's search, which then no longer finds
them either (the pages stay stored and served by id). A COURSE tombstone is a lateral join of the passage search (`Passage.courseWithdrawnBy`)
and a sub-select of each member of the pathway statement (`PathwayGroup.Member.withdrawnBy`). A withdrawn course does not
bring its documents down with it: they stay searchable, because the evidence they hold is then shown to a person with its
reason (D-657) instead of vanishing.

**D-657 — Evidence from a withdrawn course is AMBIGUOUS, never found.** `DowngradeRule.withdrawnCourse` runs first: an
EVIDENCE_FOUND whose passage belongs to a withdrawn course becomes AMBIGUOUS with "Cites <code>, withdrawn by export
<exportId>." in the rationale, after which the other rules still add theirs (the course is not on every path). The quote and its
verified span are kept, so a person can read what the institution has now withdrawn. A finding that was already AMBIGUOUS or
MISSING stays. The cited program facts a person recorded are not re-read: a person chose them (rule 1), and a fact cites a
document, not a course.

**D-658 — A withdrawn course is on no path, and a pathway that can no longer be satisfied says nothing.** `PathwayCoverage`
leaves the withdrawn members out of every group it reasons about, and a question about only withdrawn courses is FALSE
(`onEveryPath` and `onSomePath`), as the spec says. A group that lost members and can no longer be satisfied by those that
remain (a "choose 2" with one course left, credits that fall short) breaks the pathway: every other `onEveryPath` and
`onSomePath` is UNKNOWN with the group named and the withdrawn codes in the reason, never TRUE, and the fewest credits are
unknown. Before this, a group with fewer members than its minimum could not exist (creating one is refused), and the evaluator
would have said TRUE for "every path contains this course" because no path exists at all; the withdrawal is what makes that
state reachable, so it is handled where it can arise. A group that can still be satisfied is evaluated on what remains.

**D-659 — Views carry the withdrawal.** The program, course, course-list and document views (`GET /programs/{id}`,
`/programs`, `/programs/{id}/courses`, `/programs/{id}/documents`, `/documents/{id}`) carry
`withdrawn: { exportId, at } | null`, from the oldest tombstone of the record (a record two ids of an export both withdrew is one
row). No screen shows it in this item. Pathway members keep their `onEveryPath` and `onSomePath` (FALSE once withdrawn).

**D-660 — A re-run does not carry withdrawn evidence; tests, and what is left out.** `RerunChangeHandler` carried a finding to a
new rule version with its cited span and its decision, so an EVIDENCE_FOUND whose document, or whose course, an export had
withdrawn since would have stayed found: the hole AC-2b exists to close. `MappingRepository.findCarryable` reads the old mapping with
two more columns of the same statement (a lookup of the cited document and of the course of that document on
`academic_tombstone_entity_idx`), so asking costs no statement. A MATCH finding that is EVIDENCE_FOUND and cites a withdrawn
record is not carried: the new mapping is AMBIGUOUS, keeps the span so a person can read it, and appends "Downgraded to
ambiguous: Cites COUN 605, withdrawn by export <id>." (a course, as in D-657) or "Cites <file name>, withdrawn by export <id>."
(a document of a course that stays); the person's decision on the old finding is not carried either, so the new finding
needs a decision. Downgrading and not re-evaluating keeps the re-run free of a model call and of statements, and gives the
answer a fresh assessment would give for that quote (D-657). A numeric finding is carried as before: it cites a fact a person
recorded (D-657). A re-run of a course version (`rerunCourseVersion`) re-cites a stale quote against the new version's documents
only when the course is not withdrawn and only from documents no export withdrew (`DocumentRepository.findByCourseVersion` leaves
them out); otherwise the mapping returns to review as EVIDENCE_MISSING, "Cites COUN 605, withdrawn by export <id>", reopened. The
audit entry of a rule-version re-run counts `downgradedForWithdrawal`. Race: an assessment or a re-run that is already running
when a withdrawal arrives has read the record before the tombstone existed and may carry its evidence; the next assessment or
re-run corrects it, because every one reads the withdrawals again, and a person signs nothing until every mapping is decided.
Tests: `ProgramJurisdictionApiTest`; `ExportedAssessmentTest` (each tombstone kind: an export that withdraws it and then a new
assessment; the signed determination's rows are the same JSON after C2, D1, G1 and P1 are withdrawn; the minimum-count case; the
statement count); `WithdrawnEvidenceRerunTest` (a finding found, withdraw its document or its course, then RERUN_CHANGE: not
EVIDENCE_FOUND, no decision carried, and no more statements than the re-run that carries; and the course-version re-run);
`PathwayCoverageTest` (the withdrawn truth table); `LabServiceTest.aCourseWithdrawnByAnExportNeverRaisesSevereFalseAssurance` (the
demo key, every course withdrawn after the seed's assessment and the program assessed again: severe false assurance 0 / 42, every
remaining EVIDENCE_FOUND cites a course still on every path, and the answers that cited a withdrawn course are AMBIGUOUS);
`IndexUsageTest` shows `academic_tombstone_entity_idx` chosen; Rule 9, `InputValidationTableTest` and `audit-sentence.ts`.
Row-level security of `academic_tombstone` is unchanged (V029). `CountingDataSource` now also counts the statements prepared on its
connections. Not done: a screen for any of it, and a way to reinstate a withdrawn record (an id that comes back needs a new id,
D-604).
