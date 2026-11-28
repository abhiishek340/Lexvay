## AC-2b — Assess exported programs safely: target states and withdrawals

Branch `ac-exported-assessment`, migration V030, decisions D-654 to D-660 in `docs/decisions/AC-2b.md`. Folded into
`PROGRESS.md` by the orchestrator when the item merges.

## Built

- **V030**: `academic_tombstone_entity_idx (tenant_id, kind, entity_id)`.
- **Target states**: `POST /programs/{id}/jurisdictions` (ADMIN, add-only, 201, 409 for a state already a target, 404 for an
  unknown code), audited `PROGRAM_JURISDICTION_ADDED`; Rule 9, `InputValidationTableTest` and `audit-sentence.ts` and its spec.
- **Withdrawals read where the record is read**: the program, course and document statements join the tombstone
  (`Withdrawal.join`) and carry `withdrawn: { exportId, at } | null`; the pathway statement marks a withdrawn member
  (`PathwayGroup.Member.withdrawnBy`); the passage search leaves out the pages of a withdrawn document and tells which course
  of a passage was withdrawn.
- **Assessment**: `AssessmentService.start` refuses a withdrawn program with 409; `DowngradeRule.withdrawnCourse` turns evidence
  from a withdrawn course into AMBIGUOUS; `PathwayCoverage` leaves withdrawn courses out of every group, answers FALSE for a
  question about only withdrawn courses, and UNKNOWN (never TRUE) once a group that lost members cannot be satisfied.
- **Re-runs**: `RerunChangeHandler` does not carry an EVIDENCE_FOUND whose document or course was withdrawn since (AMBIGUOUS, no decision
  carried, reason "Cites ..., withdrawn by export ..."); a course-version re-run does not re-cite a withdrawn course or document (D-660).
- **Export sync**: a withdrawn pathway group is retired through `PathwayService.retire` when its tombstone is written (D-655).
- **Docs**: OPERATIONS "Assessing an exported program", RULES.md, this file and the decisions.

## Tests added or changed

`ProgramJurisdictionApiTest` (4), `WithdrawnEvidenceRerunTest` (3), `ExportedAssessmentTest` (9: the state, every tombstone kind, the signed determination, the
minimum-count case, the group retirement, the statement count), `PathwayCoverageTest` (5 withdrawn cases),
`LabServiceTest.aCourseWithdrawnByAnExportNeverRaisesSevereFalseAssurance`, `Rule9_AuditCoverageTest`,
`InputValidationTableTest` (8 rows), `IndexUsageTest` (the tombstone lookup), `PerfSeed` (withdrawals), `CountingDataSource`
(counts statements), frontend `audit-sentence.spec.ts`.

## Departures from the spec

- The program's withdrawn ids are not one extra query: each kind rides the statement that already reads it (D-656), which adds no
  statement to an assessment and keeps the pathway view and the coverage matrix consistent with it.
