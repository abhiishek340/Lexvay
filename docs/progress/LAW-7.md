### LAW-7 — A cited law that stops being in force reopens the signed determinations that cite it

Branch `law-out-of-force`, slot 8. Decisions D-816 to D-823 are in `docs/decisions/LAW-7.md`. Migration V040.

**Done**
- `RuleVersionService.recordStatus` reopens the SIGNED determinations of a rule version its new position puts out of force today, in
  the same transaction, through `ChangeService` (`onRuleStatusRecorded`), with one `RULE_STATUS` event per status row, audited as
  `CHANGE_EVENT_CREATED` and `DETERMINATION_REOPENED`. A status that keeps the rule in force asks the database nothing more.
- One definition of out of force: `RuleVersionRepository.FINAL_STATUS`, `NOT_ENDED` and `OUT_OF_FORCE`; the selection of the rule in
  force is built from the same text, and `LegalPosition.outOfForce` is its Java form (`OutOfForceParityTest`).
- V040: `RULE_STATUS` in the `change_event` kind CHECK, `rule_status`, `rule_status_on`, `rule_version_status_id`, and the SECURITY DEFINER
  function `worker_enqueue_rule_expiry()` (SEC-5's style, no flag policy) that lets the scheduler queue one job per tenant.
- `CHECK_RULE_EXPIRY`: `RuleExpiryScheduler` (00:30 UTC, `LEXVAY_RULE_EXPIRY_ENABLED`, `LEXVAY_RULE_EXPIRY_CRON`), one job per
  tenant, `CheckRuleExpiryHandler` with the injected `Clock`; idempotent (a reopened determination is no longer SIGNED).
- Re-run of a `RULE_STATUS` event assesses the affected programs again as of today (the successor version, or 409 "No rule in force"
  and the event stays open).
- The register (rows and "By program" lists) carries `ruleNoLongerInForce` and shows "Law cited is no longer in force: <status> on
  <date>" as quiet meta; the Changes screen has the "Rule status" kind and sentence; audit sentences, job noun and work-queue detail.
- EV-3: scenario `rule-repealed-after-signing` with the new steps `sign` and `repeal`; a mutation test shows the lab catches a
  register that still says the determination stands.
- Tests: `RuleStatusReopensTest`, `RuleExpiryJobTest` (fixed `MutableClock`), `Rule7_RuleStatusIsolationTest`,
  `OutOfForceParityTest`, additions to `SafeguardsKeyTest`, `AnswerKeysTest`, `LegalTimeApiTest` (a repealed rule now reopens), the
  `Rule9_AuditCoverageTest` entry, and frontend specs for the register line, the change sentence and the audit sentences.
- `docs/OPERATIONS.md`: "Rules that stop being in force", the two new steps, the two settings.

**Interpretations to review**
- Recording a status that puts the rule out of force costs one statement when nothing cites it (D-820); one that keeps it in force
  costs none.
- The nightly job uses the whole out-of-force predicate, so it also catches a non-final status that was never reopened (D-819).
- The date of the cause is the end date when it is not in the future, else the day it was found (D-818).
- A RULE_STATUS re-run assesses every program the event reopened; the Changes screen waits for the first program's job (D-821).

**Not done**
- The Review, Overview and report screens (not the report PDF or the report check) say "Reopened" without the cause.
- No end-to-end test: the seeded demo tenant's one signature is shared by the other specs, and repealing its rule would reopen it
  for them; the behaviour is covered by the backend tests and the unit specs.
