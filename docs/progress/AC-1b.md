## AC-1b — A signed determination names its pathway

Work item AC-1b in `docs/ROADMAP.md`; decisions D-663 to D-670 in `docs/decisions/AC-1b.md`. Folded into `PROGRESS.md` by the
orchestrator when the item merges.

## Built

- **V032**: `assessment_pathway_group` and `determination_pathway_group` (primary key on the pair, `forbid_change()`, forced row-level
  security, tenant index), `PATHWAY` in the `change_event` kind CHECK and the column `pathway_change` (`ADDED`, `RETIRED`).
- **Recording**: `RunAssessmentHandler` stores the group ids of its one pathway read before the first requirement
  (`AssessmentRepository.recordPathway`, one statement).
- **Signing**: `DeterminationService.sign` refuses with 409 "The pathway changed after this assessment ran; run it again" next to
  the clause for outdated versions, using `PathwayRepository.unchangedSince`; the work queue's `READY_TO_SIGN` embeds the same
  expression. It snapshots the recorded set into `determination_pathway_group` and names `pathwayGroupCount` in the audit entry.
- **Hash**: `VersionsHash.compute(rule, courses, groups)`, groups appended only when there are some.
- **Immutable membership**: `pathway_group.created_tx` and `replaces_group_id`, the trigger, `PathwayRepository.insertReplacement`,
  `PathwayService.place` as a replacement (D-669).
- **Reopening**: `ChangeKind.PATHWAY`; `PathwayService.add` and `retire` call `ChangeService.onPathwayGroupChanged`, which creates the
  event, reopens the program's signed determinations (own catalog year) and audits `DETERMINATION_REOPENED` and `CHANGE_EVENT_CREATED`
  (`kind=PATHWAY`). Re-running a PATHWAY change assesses the program again.
- **Report and package**: "Pathway groups locked" and one line per group in the report header; `pathway-groups.csv` and `pathwayGroups`
  in `determination.json`; README text.
- **Frontend**: `change-kind.ts` ("Pathway"), the sentence "<program> pathway changed: <label> added|retired" in `change-row.ts`, the
  `ChangeEvent` model, the work queue's change detail and the audit sentences for `kind=PATHWAY`.
- **Docs**: the AC-1 follow-up is removed from ROADMAP; RULES (rule 6 row) and OPERATIONS (package contents) name the new pieces.

## Tests added or changed

`PathwayDeterminationTest` (9: the assessment stores its groups; signing refused after a group is added or retired; snapshot and hash;
a program without groups hashes exactly as the earlier code did; retiring reopens and creates the event with its audit entries; the
re-run; a group of another catalog year creates no event; the report), `Rule6_PathwayLockTablesTest` (append-only, isolation, forced RLS for both
tables), `Rule6_VersionsHashTest` (values computed outside the code base for the pre-AC-1b material), `WorkQueueApiTest` (a changed
pathway leaves ready-to-sign and opens a change), `PackageApiTest` and `PackageSeedTest` (`pathway-groups.csv`, `pathwayGroups`),
`IndexUsageTest` (the sign-time guard has no sequential scan and uses a `pathway_group` index), `DeterminationApiTest`,
`RegisterApiTest` and `Rule6_DeterminationLockTest` (the hash with groups); frontend `change-row.spec.ts`, `work-queue.spec.ts`,
`audit-sentence.spec.ts`.

## Test results

`make backend-test`: 1814 tests, 0 failures, BUILD SUCCESS. `make eval-lab`: severe false assurance 0 / 42, RESULT: pass. `make frontend-test`: 55 files, 456 tests passed (after rebasing on main).
`LEXVAY_E2E_SLOT=8 make e2e`: 62 passed, 8 skipped (as before), exit 0. `IndexUsageTest` (perf group): passed; the sign-time guard's plan is in
`backend/target/perf/sign-pathway-guard-plan.txt`.

## Reported to the orchestrator

- The spec's "creating or retiring a group creates a change event" is narrowed to programs that have an assessment (D-667): without
  that, the seed and every export sync start with open changes, and no determination can exist for such a program.
- A pathway is the groups of the program's own catalog year, the ones the evaluator reads (D-663); a group of another year creates no
  event (D-667).
- Membership is immutable (the orchestrator's decision, D-669): a trigger in V032 refuses an append to a group made by an earlier
  transaction, and placing a course makes a replacement group, retires the old one and raises one `COURSE_ADDED` event.
- The spec does not say what re-running a pathway change does; it starts an assessment (D-668).
- Assessments that ran before AC-1b recorded nothing and cannot be signed for a program with groups until they run again (D-665).
- The frontend changed in more places than `change-kind.ts` (model, work-queue wording, audit sentences), because a PATHWAY event
  would otherwise be called a rule version there.
