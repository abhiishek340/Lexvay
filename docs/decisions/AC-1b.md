### AC-1b — A signed determination names its pathway (D-663 to D-670)

Work item AC-1b in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-663 — The version of a pathway is the set of its active group ids, in the program's own catalog year.** A group is
created and retired, never edited (D-586), so its id names an exact version. The set is the groups of the program's catalog
year that no row of `pathway_group_retirement` retires: the groups `PathwayRepository.ACTIVE_GROUPS` hands to the evaluator,
so what an assessment records is what it evaluated. A group of another catalog year is not part of the set (the evaluator
does not read it). V030 adds `assessment_pathway_group (assessment_id, pathway_group_id, tenant_id)` and
`determination_pathway_group`, in the shape of `determination_course_version`: primary key on the pair, `created_at` and
`created_by`, `forbid_change()` triggers, forced row-level security with the policy and tenant index of V002. The primary
key serves the sign-time read; no other index is needed. Rejected: recording the groups' labels and minimums (they are
the group, and the group does not change), and a version counter on the program (a second source of truth).

**D-664 — The hash appends the groups only when there are some, so no stored hash changes.** `VersionsHash.compute(ruleVersionId,
courseVersionIds, pathwayGroupIds)` hashes the material as before, `rule_version:<id>` then the sorted `course_version:<id>`
lines, and appends `\npathway_group:<id>` lines (sorted) only when the set is not empty. A determination without groups
therefore hashes byte for byte as it did before AC-1b, and every hash stored earlier still verifies; there is nothing to
migrate. `Rule6_VersionsHashTest` pins two values computed outside the code base (the SHA-256 of the earlier material with
two course versions, and with none) and one with a group. The two-argument form is gone: one definition, no second path
to the hash. Signing snapshots the set into `determination_pathway_group` in one multi-row insert and names it in the audit
detail (`pathwayGroupCount`); the read model of a determination carries `pathwayGroupIds`.

**D-665 — The signing guard has one more clause, and the work queue shares its definition.** `DeterminationService.sign`
refuses with 409 "The pathway changed after this assessment ran; run it again" when the program's active groups differ from
the ones the assessment recorded, right after the clause for mappings that "still need a review decision or cite an outdated
version" and in the same method, as that clause's sibling. The comparison is `PathwayRepository.unchangedSince`, one SQL
expression (sorted array of the active group ids equals sorted array of the recorded ones, served by
`pathway_group_program_idx` and the primary key of `assessment_pathway_group`). The work queue's `READY_TO_SIGN` embeds the
same expression, so the queue still offers exactly what `POST /determinations` accepts (D-192) and cannot drift from it. The
signed set is the assessment's recorded set, which the guard has just shown equal to the current one: the snapshot and hash
describe what was assessed, not a second read that a concurrent change could have moved. An assessment that ran before
AC-1b recorded nothing, so it cannot be signed for a program that has groups until it is run again; nothing is backfilled,
because recording the current groups for an old assessment would claim a fact that was never observed. A signed determination
is untouched.

**D-666 — The assessment records its pathway before its first requirement, from the read it evaluates with.**
`RunAssessmentHandler` takes the group ids from `MappingProducer.Basis` (`PathwayCoverage.groupIds`), the one pathway read of
the run (D-591), and inserts them in a transaction of their own before the first requirement, in one statement
(`AssessmentRepository.recordPathway`, `ON CONFLICT DO NOTHING`). Job retries after a crash keep what the first attempt recorded;
a pathway that changed in between is caught by the signing guard, which compares with the first record. A program without
groups records no rows, and its determinations hash as before (D-664).

**D-667 — A pathway change is a change event, and it reopens like a course version change.** `ChangeKind.PATHWAY`, and V030
widens the kind CHECK. `old_id` and `new_id` are both the id of the group (both are required), and the new column
`pathway_change` (`ADDED`, `RETIRED`, required exactly for this kind) says what happened, because the Changes sentence
needs it. `PathwayService.add` and `retire` call `ChangeService.onPathwayGroupChanged` in their own transaction, whoever the actor
is (a person, or the system for an export sync): it inserts the event, reopens the program's `SIGNED` determinations, audits
each as `DETERMINATION_REOPENED` with the event id (as a course version change does), and audits `CHANGE_EVENT_CREATED` with
`kind=PATHWAY`. Only a group of the program's own catalog year reopens determinations (D-663); one of another year is recorded and
reopens nothing. A program that has never been assessed has nothing resting on its pathway, so setting it up (the seed does,
and an export sync, and a person before the first assessment) creates no event: the audit entries `PATHWAY_GROUP_CREATED` and
`PATHWAY_GROUP_RETIRED` still say what happened. Without that, every seeded tenant starts with open changes for the groups it
replaced before its first assessment. This narrows the spec's "creating or retiring a group of a program creates a change event"
to programs that have an assessment; no determination can exist for the others. Every determination of the program is reopened, not only the ones whose snapshot holds the group: a
created group is in no snapshot, and one that was retired was in the snapshot of exactly the determinations that rested on it,
so for a retirement the two are the same set, and for a creation the program's determinations are the ones the new group applies to.
The Changes screen's list view finds what an event reopened through the `DETERMINATION_REOPENED` entries that carry its id
(`audit_log_entity_idx` serves it). The view adds `programId`, `programName`, `groupLabel` and `pathwayChange`; the work queue's
`CHANGES_OPEN` and the overview's open changes include PATHWAY events through `AFFECTS_PROGRAM`.

**D-668 — Re-running a pathway change assesses the program again.** The spec names no action for it, and an event that nothing
could close would stay open for ever. `POST /change-events/{id}/rerun` for a PATHWAY event starts an assessment of the program
through `AssessmentService.start` (so its refusal when no rule is in force applies, and `ASSESSMENT_STARTED` is audited), closes
the event, audits `CHANGE_RERUN_REQUESTED` with `kind=PATHWAY` and returns the assessment's job, which the Changes screen already
waits for. The new assessment records the pathway in force and its mappings are decided from the start; nothing is carried over from
the earlier assessment, as the pathway touches the downgrade of every cited course (D-591). The action reads "Re-run assessment",
as for a rule change.

**D-669 — What this does not cover, reported.** (1) Placing a course in a group when it is created (D-588) appends a member to a
group that already exists, or makes the "Required courses" or "Electives" group when none is active. Neither raises an event: a
course is created, not the pathway edited, and a new course never reopened a determination either (it has no earlier version).
A group made this way is a new id, so an unsigned assessment is refused by the guard (D-665) and the next assessment records it;
an appended member leaves the group id, and so the recorded set, as it was. A signed determination does not learn that a course
joined a group. Closing this takes either a change event for a membership append or immutable membership per group (a new
group per change), which is a decision for the orchestrator. (2) The report and the package name the groups as they are now
(label, kind, minimum), which for a group never edited is what was signed.

**D-670 — The report and the package list the groups under the versions.** The evidence report's header has "Pathway groups
locked: n" and one "Pathway group: <label>, <kind>, minimum <...>" line per group after "Course versions locked" (nothing when a
determination has none); the minimum reads "2 courses", "9 credits" or "not recorded" and is absent for an `ALL_OF` group, which asks
for every course. The evidence package adds `pathway-groups.csv` (Group, Catalog year, Kind, Minimum; the header row alone when
there are none) after `quotes.csv`, `pathwayGroups` in `determination.json`, and the README names the groups. The report check
(F14) compares the SHA-256 of the file with the one stored for the report, so it keeps working: a report made before AC-1b has the
bytes it had. `LockedPathwayGroup` is the one description of a locked group for both.
