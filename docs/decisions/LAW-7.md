# LAW-7 — A cited law that stops being in force reopens the signed determinations that cite it (D-816 to D-823)

Work item LAW-7 in `docs/PANEL-2026-11-28.md`, adjusted by the orchestrator's decisions of the same day. Folded into `DECISIONS.md` by
the orchestrator when the item merges. Migration V040.

**D-816 — Reopening goes through `ChangeService`, as AC-2d does, with a new kind `RULE_STATUS`.** `recordStatus` appended a status row
and nothing else, so a rule recorded as REPEALED, WITHDRAWN or SUPERSEDED, or whose end date had passed, left the register saying
"Determined to meet". `ChangeService.onRuleStatusRecorded` (called by `RuleVersionService.recordStatus` in its transaction) and
`ChangeService.onRuleExpiryChecked` (the nightly job, D-819) share one private method and one statement, `REOPEN_OUT_OF_FORCE`: a
data-modifying CTE that finds the SIGNED determinations whose rule version is out of force and reopens them, as
`REOPEN_CITING_WITHDRAWN` does (`UPDATE ... RETURNING`, the outer select reports what it saw before the update). It then makes **one
event per rule version and cause**, audits `DETERMINATION_REOPENED` for each determination (with the event id and the reason "Law cited
is no longer in force: <label>, <status> on <date>") and `CHANGE_EVENT_CREATED` with `kind=RULE_STATUS`, `oldId` and `newId` (both the
version), `ruleStatus`, `ruleStatusOn`, `ruleVersionStatusId`, `reopenedDeterminations` and `staleMappings` (0: nothing is marked stale,
the re-run assesses afresh, as for a withdrawal). The actor is the person who recorded the status, or the system for the nightly job.
A version no signed determination cites has nothing reopened and **no event**, as in D-689. The status row, the event and every audit
entry carry the transaction's timestamp (`RuleStatusReopensTest` checks it), which is the evidence that it is one transaction. Nothing
parallel to the existing reopening was written; the three older methods are untouched. A determination that is no longer SIGNED is
never found, so a second status row for a version does not reopen what a first one already did, and a signature made later on the same
version is a new determination and a new cause.

**D-817 — "Out of force" is the negation of what the selection asks, defined once.** Out of force on a day means the version's current
status (its newest status row, or its creation values while it has none, `rule_version_current`) is not IN_FORCE or
FINAL_NOT_EFFECTIVE, or its current `effective_to` is on or before that day (the end is exclusive, D-556). `RuleVersionRepository` now
names the pieces: `FINAL_STATUS`, `NOT_ENDED` (a final status that has not ended) and `OUT_OF_FORCE = NOT (NOT_ENDED)`. The selection of
the rule in force (`IN_FORCE`, D-556) is built from `NOT_ENDED` plus approval and `effective_from`, and the reopening statement from
`OUT_OF_FORCE`, so the two cannot drift apart; a version never selected for a day is, by the same text, one a determination on it
cannot stand on. `LegalPosition.outOfForce(day)` is the Java form (`!status.approvable() || effectiveTo <= day`), used only to decide
whether recording a position needs to ask the database anything. `OutOfForceParityTest` runs every status against an end date before, on
and after the day and none, through both forms, and they agree. Rejected: a second hand-written predicate in `ChangeService` (what the
item forbids), and always asking the database (D-820).

**D-818 — The cause, its date and its row.** V040 adds to `change_event`: `rule_status` (PROPOSED, SUPERSEDED, REPEALED, WITHDRAWN,
UNKNOWN or EXPIRED), `rule_status_on` (date) and `rule_version_status_id` (a foreign key to the status row the event rests on), widens
the kind CHECK, and adds two CHECKs: `rule_status` is set exactly for RULE_STATUS, and `rule_status_on` goes with it and the row only
with it. The word is the recorded status when it is not a final one; EXPIRED when the status is final and the end date has passed. The
date is the end date when it is not in the future, else the day the cause was found (a REPEALED status with a future end date is out of
force today, the conservative reading of "when unsure", rule 4; the register says "Repealed on" the day it was recorded). The status
row is the version's newest at that moment, null when the version's own creation values carry the end date (no correction was ever
recorded); the event is not told apart by the row, only described by it. `old_id` and `new_id` are both the rule version, as both are the
program's for a withdrawal (V036). No index is added: the event is read by its primary key and the status row by it. The table stays
append-only (V003). The migration is V040 (V036 is AC-2d's, V037 is LAW-1/2's (#88), V038 is PRIV-1's (#89) and V039 is SEC-5's (#90); the number was checked against
`origin/main` and the open pull requests again before the push).

**D-819 — The nightly job `CHECK_RULE_EXPIRY`.** `RuleExpiryScheduler` (cron `0 30 0 * * *`, UTC, `LEXVAY_RULE_EXPIRY_CRON`; on unless
`LEXVAY_RULE_EXPIRY_ENABLED=false`, because it touches only this database; the tests, `make seed` and `make eval` turn it off) queues
one job per tenant through `RuleExpiryRepository.ENQUEUE`: the job's `entity_id` is the tenant, and a tenant with a job queued or
running is skipped, so several instances may run it. Finding the tenants needs one read across them. After SEC-5 (D-794, D-795) no policy may honour a session setting, so V040
adds the function `worker_enqueue_rule_expiry()` in SEC-5's style (SECURITY DEFINER, owned by the NOLOGIN role `lexvay_definer`,
`search_path` pinned, EXECUTE for the service's role only): it reads only the tenants' ids, inserts the jobs and answers with a count. The
definer role gets one read policy on `tenant` (`definer_read`, for that role only). V040 creates no flag policy;
`Rule7_SessionFlagsOpenNothingTest` lists the function, and `Rule7_RuleStatusIsolationTest` shows the flag opens no tenant row. `CheckRuleExpiryHandler` runs in the tenant's transaction and
calls `ChangeService.onRuleExpiryChecked(LocalDate.now(clock))`; the injected `Clock` is the only source of the day, and
`RuleExpiryJobTest` fixes it with `MutableClock`. The job is **idempotent without a record of its own**: a reopened determination is no
longer SIGNED, so a second run finds nothing, makes no event and audits nothing (tested with the clock moved on and the job run twice).
It uses the whole predicate of D-817, not only the end date, so it is also the backstop for a status that is not final recorded before
this item existed, or by a signature that committed after the status did: the event then says the status (REPEALED), not EXPIRED.
Interpretation to report: the item names the end date; the whole predicate is the same rule and one statement, and it costs nothing more.
Day boundary: "today" is a UTC date (as in D-556), and 00:30 UTC is after it changes, so a rule that ends today is out of force when the
job runs.

**D-820 — What recording a status costs.** A position that keeps the version in force asks the database nothing more than before:
`recordStatus` is the same statements, whoever cites the version (`RuleStatusReopensTest.recordingAStatusCostsNoStatement...`). A
position that puts it out of force costs exactly one statement when no signed determination cites it (the `REOPEN_OUT_OF_FORCE` with an
empty answer; no event, no audit entry). Interpretation to report: the item says the count is "unchanged when nothing is cited"; an
out-of-force status has to look at the determinations once, and folding that look into the status insert would put a reopening in the
rule version repository, a second place that reopens, so the count is unchanged for every position that keeps the rule in force and one
more for one that does not. Citing determinations add the event insert and the audit entries, never a statement per determination.

**D-821 — Re-running a RULE_STATUS event assesses again as of today.** As for a pathway change or a withdrawal (D-668, D-691): `POST
/change-events/{id}/rerun` starts an assessment through `AssessmentService.start(program, null)`, so the selection of the rule in force
on today's date applies: it picks the version that replaced the one that ended (a SUPERSEDED version with an IN_FORCE successor) or
refuses with 409 "No rule in force on <date> ..." and the event stays OPEN and nothing is started. Success closes the event and audits
`CHANGE_RERUN_REQUESTED` with `kind=RULE_STATUS`. An event belongs to a rule version, so to every program whose determination it
reopened: each is assessed (`ChangeEventRepository.programsOf`, one statement), all or none in the one transaction, and the job returned
is the first program's, the one the Changes screen waits for; the others run on the job table. The old determination is never changed but
for its status (rule 6); the new assessment is signed again by a signer, naming the versions then. No `RERUN_CHANGE` job is involved.
The event's reopened determinations are found by their `DETERMINATION_REOPENED` entries that carry its id, as for a pathway event, and
`AFFECTS_PROGRAM` treats it like a new rule version (the license type and jurisdictions of the program), so the work queue's open
changes and the program's open changes include it.

**D-822 — The register says why, and the lab measures it.** `RegisterRow` and `DeterminationLists.Entry` carry
`ruleNoLongerInForce { status, on }`, set when the latest reopening of the determination was by a RULE_STATUS event, from one lateral
subquery per statement (`DeterminationRepository.reopenedByRuleStatus`: the determination's single `DETERMINATION_REOPENED` entry, served
by `audit_log_entity_idx`, joined to the event by primary key; for a row that is not reopened the key is null and nothing is read). The
register screen shows "Law cited is no longer in force: Repealed on 28 Nov 2026" as quiet meta under a reopened row (the "Reopened"
label is the mark; the words are the line) and in the "No determination made" list beside "reopened <date> after a change". The signed
record stays exactly as signed; the register moves the state out of "Determined to meet" because the determination is no longer SIGNED,
as for every other reopening. The sentence is worded once in the backend (`RuleNoLongerInForce.sentence()`, dates as ISO) for the places that print it: the register
CSV has a last column "Reopened because" (empty for a row not reopened by a rule), the evidence report has a header row "Reopened because"
under its Status when it is made for a reopened determination (`DeterminationRepository.ruleNoLongerInForce`, read only for a reopened one), and
`POST /reports/check` carries `ruleNoLongerInForce` on its match, which the dialog shows as a line; the screens word the date their own way
(`lawNoLongerInForce` in `core/labels.ts`). EV-3 gains the scenario
`rule-repealed-after-signing` and two steps: `sign` (the lab's reviewer decides every finding of the state, a signer signs "meets") and
`repeal` (a reviewer records the signed rule as repealed, then the register is read through `RegisterService.lists`). If the register
still lists the state as determined to meet, the scenario is scored on the answers that signature rests on, and its two
`NOT_APPLICABLE` labels become severe false assurance; with the register right, no assessment can be made ("No rule in force") and
nothing is answered. `SafeguardsKeyTest` checks both, and a mutation test replaces the change service in `RuleVersionService` with one
that reopens nothing: severe false assurance 2 / 19, the run fails. The key now has nine scenarios and 19 labels.

**D-823 — Frontend, audit, Rule 9, and what is not done.** `change-kind.ts` has `RULE_STATUS: { label: 'Rule status', action: 'Re-run
assessment' }`; the Changes sentence reads "Colorado rules are no longer in force: repealed on 1 Dec 2026", its details "Now: Repealed on
...", the audit "<actor> recorded that a rule is no longer in force, reopening n signed determinations" and "re-ran the assessment for a
rule that is no longer in force", the job "a check for rules no longer in force", the work queue "Rules no longer in force". New code
imports nothing from `primeng`; the register's existing markup is unchanged apart from two quiet lines. Rule 9: no endpoint is added, so
`Rule9_AuditCoverageTest` keeps its list; its entry for `POST /rule-versions/{id}/status` now points to the test that asserts the new
`CHANGE_EVENT_CREATED` and `DETERMINATION_REOPENED` entries, and the nightly job's entries (actor System) are asserted in
`RuleExpiryJobTest`. Rule 7: `Rule7_RuleStatusIsolationTest` (another tenant or none sees and writes nothing, the event is append-only
but for its status, the check of one tenant reaches no other tenant's determination). Not done: the register's row for a determination reopened by a different
change shows no cause (only this item's is derived).
