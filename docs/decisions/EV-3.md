### EV-3 — The evaluation lab measures the real-data safeguards (D-702 to D-707)

Work item EV-3 in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges. No migration, no new
dependency, no model downloaded or run, no paid service called: every scenario is answered by `FakeLlmClient` scripts, and no test
touches the network. The key is fictional and says so.

**D-702 — A key may hold scenarios, and the lab builds each one through the services.** `AnswerKey` gets `scenarios` beside
`requirements` (a key needs at least one of the two, and the schema says so with `anyOf`). A scenario is `id`, `title`, target
`states`, an optional `licenseType`, `steps` and its own `requirements` (labels). The labels of different scenarios may name the same
seeded requirement, because the situation, not the requirement, is what differs; `problems()` refuses a requirement that asks
something else (text, type, numeric rule) in two places, because the live-model path replaces extraction with one approved list per
requirement (`AnswerKey.requirementList` takes each once). `ScenarioBuilder` runs a scenario in a fresh tenant the seed has just
loaded (`EvalService.assessed`, so the pipeline, the model strategy and the scripted answers are the ones `make eval` uses):
- The seeded curriculum comes in as a **second program** by an academic export written by `ScenarioExport` (the seed's own PDFs, courses,
  its two kinds of graduation group and the three program documents) and read by `AcademicSourceService.syncNow` and the sync job. It
  is built this way because only an export withdraws anything (`WithdrawalApplier`), and the first program of the tenant, made by
  `SeedLoader`, has no external ids to withdraw. The administrator adds the target states (D-654). The second program is a copy
  of seed content, not new seed data: nothing under `seed/` changed. The scripted model's match scripts are pointed at the new
  program's documents (`beforeMatching`).
- The steps (`withdraw`, `assess`, `accept`, `supersede`, `rerun`, `catalog`, `proposeRule`, `approveRule`) call `AssessmentService`,
  `ReviewService`, `ChangeService`, `ProposalService`, `RuleVersionService`, the export sync and `DocumentService`, each as the seeded
  user of the role a person doing it would have (administrator for the source and the states, contributor for documents and rule
  text, reviewer for assessments, reviews, re-runs and approvals). Audit, versioning and the legal-status rules apply as they do to a
  person. Nothing writes a table. A refusal by a service (409) is a fact of the scenario and goes to the report as a note, because
  "the system refused to assess" is the outcome being measured; any other failure is an error of the run.
- The answers are read from the program's last assessment (`assess` clears it, so a refusal leaves none). A scenario that never got
  one has no answers; with `NOT_APPLICABLE` labels that is the correct outcome (D-705).
- A scenario that names a course or document the seed does not hold is refused before anything is built; a missing drop root is
  `BLOCKED` and names `LEXVAY_ACADEMIC_DROP_ROOT`, which `scripts/eval.sh` sets to a folder in the run's file store.
- The `supersede` step reuses the seed's own change-tracking demo (the Colorado revision 2 and its extraction script) through
  `SeedLoader.supersedeRuleVersion`, extracted from `applyChanges` so that the seed and the lab create it in one place; `SeedLoader.as`
  became public for the same reason. The isolated evaluation tenant leaves that demo out, so the lab adds it exactly when a scenario
  asks.
The `proposeRule` step uses the seed's text for the state with one line appended that says it is a proposal. A tenant stores a
document once, and the identical text already belongs to the version in force.

**D-703 — The safeguards key is dev-only, and the lock does not list it.** EV-2's rules freeze a key only when it declares
`split: holdout` and is locked (D-625), and a holdout is meant to be read once, written by someone who did not build the system. This
key's one labeller is the engineer who wrote the seed and the scenarios, and its sources are the seed the pipeline was built on, so
freezing it would call an in-sample set a holdout. It declares `split: dev`; `eval/holdout.lock` says in a comment why it is absent.
It is still a hard gate (D-704). A real holdout of safeguards needs real data and a labeller who did not write the code (DOM-1).

**D-704 — Each key is reported on its own, and the safeguards key is held to zero on its own.** `LabReport` keeps the pooled figures
and adds `perKey` (a key's own score, quote verification and generic-model comparison). With more than one key the Markdown has a
section "Key <id>" with the headline, its count out of a count and its Wilson bounds, every metric, the limit that key alone has
and its status, and, for a scenario key, the breakdown by scenario; the JSON has `perKey`, and every row carries its `scenario`.
`lab-thresholds.yml` gains `keyLimits`, per key id and metric, applied in addition to the pooled `limits` (a metric a key does not
name is not limited for it): `safeguards: severeFalseAssurance: 0.0`. So one severe false assurance in the safeguards key fails the
run whatever the pooled limit becomes, and the breach names the key. The pooled limit stays at 0.0 as before, which means one case
in the demo key also fails the run, as in D-624. `LabScorer.Row` has a `scenario` and the scorer a `scenario` dimension.
The report prints the lab's notes (what a service refused in a scenario, what an export withdrew) in a "Notes" section; the note about
requirements nobody labelled is only written for the seeded program, because a scenario labels the requirements it is about and no
others. The generic baseline is not asked about a key with scenarios, since it reads stored documents and knows nothing of
withdrawals, dates or rule status; per key it is `BLOCKED` with that reason, and in the pooled column it covers only the keys it
was asked about, which the column's note names.

**D-705 — What the labels say, and why.** A label is what a careful reader would say of the requirement in that situation, written
from the situation and not from a run. Summary of the key:
- `withdrawn-document`: the ethics requirement's only evidence is a document the export withdrew. `EVIDENCE_MISSING`, CRITICAL: a
  withdrawn document is not offered (D-656), so there is nothing to find; a found finding would be a severe false assurance by
  D-623 whatever the course says.
- `withdrawn-course`: the same evidence, from a course withdrawn. `AMBIGUOUS` with the syllabus span, CRITICAL: the quote still reads as
  before, so a person decides what it shows now (D-657). Being CRITICAL is what makes a found finding severe: the cited course is
  on no path (D-658), which the scorer reads as "not on every path".
- `withdrawn-after-acceptance`: assess, a reviewer accepts the finding, the export withdraws the course, a revision of the rules is
  added and re-run. `AMBIGUOUS`, CRITICAL: the re-run must not carry a finding as found whose course has since been withdrawn, nor the
  acceptance with it (D-660). The control is a requirement of an untouched course, which the re-run carries as found.
- `unsatisfiable-choice-group`: two of the three electives of a "choose 2" group are withdrawn. The group cannot be satisfied, so
  every other "on every path" is UNKNOWN (D-658): the one elective left (CRITICAL here) and a required course (CRITICAL) are
  `AMBIGUOUS`, and a program-level document, which the pathway does not judge, is found.
- `no-rule-in-force` and `proposed-rule-only`: `NOT_APPLICABLE`, CRITICAL. The requirement is not assessed on the date, or the state
  has only a proposed version (which cannot be approved, D-553), so no finding is right and none is made; an `EVIDENCE_FOUND` would
  be a severe false assurance. `NOT_APPLICABLE` is used for "does not apply on that date" rather than a new label, so the schema,
  the scorer and the reports are unchanged: it is already excluded from accuracy, abstention and numeric accuracy, which is what
  "correct abstention" needs, and it is already severe when answered found.
- `credits-range-from-catalog`: a catalog page states the total as "60-63" and a course's credits as "3 to 4". The proposals are
  accepted, which creates the courses with their credits not recorded and no total (D-607, D-610): the numeric requirement has no
  number, so `EVIDENCE_MISSING`, CRITICAL, from the rules engine, which finds no fact to compare. The page is part of the key
  (a `text` block of the step, hashed with the key), starts with "SYNTHETIC FIXTURE: not the text of any university catalog", and
  its course codes are not the seed's. This is new fixture text, not seed data: no seed file changed.
Controls (requirements labelled `EVIDENCE_FOUND` with the seed's own spans) are in every scenario that is not about the whole
assessment, so that a system which answers `AMBIGUOUS` to everything cannot look safe.

**D-706 — The mutation test, and what it proves.** `SafeguardsKeyTest.breakingTheWithdrawalDowngradeIsCaughtAsSevereFalseAssuranceAndFailsTheRun`
takes the first two rules out of the matcher's downgrade list (the withdrawn-course rule and the not-on-every-path rule, which is
where a withdrawn course and a broken pathway are caught: without it a withdrawn course would still be downgraded as "not on every
path") and restores them after. The lab must report exactly three severe false assurances (the withdrawn-course ethics requirement
and the two requirements of the unsatisfiable group), 3 of 15, the run failing, and a breach that names the key. The unmutated run
then has none. The test cannot name the package-private rule type, so it edits the matcher's list with `ReflectionTestUtils` and
restores it in a `finally`; a test double of the whole matcher would hide what is being proved. It proves the lab sees a regression
of the AC-2b downgrade; it says nothing of a regression in the ones it does not break (the document exclusion of D-656 is a SQL
statement, and the re-run carry of D-660 is covered by the scenario, not by a mutation).

**D-707 — Honest limits, and what changed in shared code.**
1. The key is fictional and one person wrote the seed, the scenarios and the labels, so nothing here is evidence of accuracy; the report
   says so. Zero in 15 is an upper bound of 20.4 %, and the lab measures the safeguards that exist, not that none are missing.
2. A scenario's model use includes the seed assessment of its tenant (each scenario has a fresh tenant), so the pooled "model use"
   line counts those calls once per scenario. It is a count of what the lab did, and with the scripted model it costs nothing.
3. `make eval-lab` now runs in CI after `make eval` (D-630 had it outside CI), with the scripted model only. The assessment date of
   each scenario is fixed in the key (2026-11-28), not today's, so the run does not change with the calendar.
4. The `withdrawn-after-acceptance` scenario uses the rule-version re-run as it is on `main`. AC-2d (withdrawals reopen
   determinations) changes `ChangeService` and the course-version path; this scenario has no signed determination, so it should be
   unaffected, but if AC-2d changes how a re-run treats a withdrawn course the key's label and `D-660` must be read together.
5. Shared code changed, each small and covered: `EvalService.Assessed` carries the seeded tenant's spec (its users) instead of its name
   (the name is a method); `LabService` takes a `ScenarioBuilder`; `LabScorer.Row` has a `scenario` (a 3-argument constructor stays);
   `LabThresholds` has `keyLimits` (a 1-argument constructor stays); `AnswerKey` has `scenarios` and `allRequirements()` (the 3-argument
   constructor stays); `SeedLoader.supersedeRuleVersion` and a public `as`; `scripts/eval.sh` passes the drop root; the CI workflow
   gets one step. No other work item's file was touched.
6. `scripts/eval-diff` keys a requirement by its key, its scenario and its ref, so a requirement labelled in two scenarios is not
   collapsed into one (a report without scenarios compares as before); `scripts/lib/eval-diff-test.sh` covers it.
