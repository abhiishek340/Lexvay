# LAW-3 decisions (D-832 to D-839)

Work item LAW-3 of `docs/PANEL-2026-11-28.md`: requirement scope (program education, applicant condition, after the degree, outside
what evidence can show) and a "Not assessed by this determination" section. Utah 58-60-405(1) mixes what a degree program teaches
with 1,200 hours of supervised work, an examination, suicide-prevention training and a background check, and under the proposed rule
the NCE pass that defines an "equivalent field of study". None of those can be shown by a program's curriculum documents, so each
used to become `EVIDENCE_MISSING`, which a reviewer either confirmed as a gap the program cannot close or deleted. Evidence class:
fixtures and local runs; the 58-60-405 shape is synthetic and no law text is committed. Folded into `DECISIONS.md` by the
orchestrator when the item merges.

**D-832 Scope is part of the list a person approves, stored on the requirement, and a list is approved only when it is complete.**
`requirement.scope` (`PROGRAM_EDUCATION`, `APPLICANT_CONDITION`, `POST_DEGREE`, `OUTSIDE_EVIDENCE_SCOPE`, a CHECK) and
`requirement.scope_basis` (the citation that places it there, a non-blank CHECK) are columns of the requirement row, so they are
locked with the list when it is approved (the existing `requirement_locked` trigger covers them; a test updates each) and a
correction is a new rule version, as for every other field (product rule 5). Both are null in a list nobody has approved.
`RuleVersionService.approveRequirements` refuses with 409 a list in which any requirement lacks a scope or a citation and names the
refs, and (an addition to the work item, below) a list with no program-education requirement. A trigger on `rule_version` repeats
the first refusal for any other path to the column. Migration `V042` (the next free number: V039 is SEC-5, V040 is LAW-7, V041 is SEC-11).

**D-833 Every requirement before LAW-3 becomes program education, with the migration as its stated basis.** The owner's decision:
`UPDATE requirement SET scope = 'PROGRAM_EDUCATION', scope_basis = 'Set by migration: every requirement before LAW-3 was treated as
program education' WHERE scope IS NULL`, in the same migration, with row-level security and the approval lock lifted for its
duration and restored after it, as V012 does. It touches rows of approved rule versions, which is the one place a locked row is
written, because the columns are new and the alternative, a null scope on a signed rule, would fail the completeness check for
every record already signed. `RequirementScopeBackfillTest` runs that statement, read from the migration file, against a temporary
table, as `RequirementOrdinalBackfillTest` does for V012.

**D-834 There is one predicate for "assessed", and a requirement that is not assessed has no mapping row.** `Requirement.assessed()`
is `scope == PROGRAM_EDUCATION`. It is asked by `RunAssessmentHandler` (which requirements are mapped), `RerunChangeHandler` (which
requirements of a new rule version are carried over or evaluated afresh) and `EvidenceManifestService` (which requirements a
missing document blocks); the screens read it as `isAssessed(scope)` (`core/rules.ts`) and the approval dialog's counts use it. The
coverage matrix, the signing gate (`countByJurisdiction`, `countUndecided`) and the work queue's READY_TO_SIGN read mappings only,
so a requirement without a mapping is never on coverage, never blocks signing and never counts, with no filter of their own to keep
in step. The database repeats the rule once, as a trigger that refuses an insert into `mapping` for a requirement whose scope is not
`PROGRAM_EDUCATION` (`RequirementScopeApiTest.theDatabaseRefusesAMappingForARequirementThatIsNotAssessed`), so no path can map what
is not assessed. A sign attempt for a state whose rule has only conditions after the degree cannot arise, because approval refuses
such a list (D-832); the existing "no mappings" refusal stays for any other case.

**D-835 What is not assessed is listed, from the rule version, beside every record that names it.** `NotAssessedRequirement`
(state, ref, title, text, scope, the scope in words, the citation) is read by `RuleVersionRepository.notAssessed` from the
requirements of the rule versions in question, filtered by `!assessed()`: one statement, no per-requirement query. The mappings
read model (`GET /assessments/{id}/mappings`) carries `notAssessed` for the rule versions of its current mappings (so after a re-run
it is the new version's); the evidence report has a section "Not assessed by this determination" after the assessed requirements,
with each requirement, its scope in words and its basis, and a header line with both counts ("Requirements assessed", "Requirements
not assessed"); `determination.json` of the evidence package has a `notAssessed` array; the package README says so in one sentence.
All three read the determination's own rule version, so a later change cannot alter what a signed record lists.

**D-836 The versions hash does not change, because scope lives in the rule version.** `VersionsHash.compute` is over the rule
version id, the course version ids and the pathway group ids (D-056, D-664). A requirement's scope is a column of an immutable
requirement row of a rule version whose id is in the hash, so changing any scope means another rule version and another hash; no
stored hash is invalidated, and nothing new is hashed. `RequirementScopeApiTest` signs a determination of a 58-60-405-shaped rule
and recomputes the hash from the rule version, the course versions and the pathway groups it names. In the diff and the re-run,
`RequirementComparison` has two new aspects: `SCOPE` (affects evaluation: a requirement that leaves program education loses its
mapping on the re-run, one that enters it is evaluated afresh) and `SCOPE_BASIS` (does not: the citation changed, the scope did not).

**D-837 The model proposes a scope and a person confirms it by approving; the proposal is audited, not trusted.**
`extract-v3.system.txt` (v2 stays on disk, `ExtractRequirementsHandler.PROMPT_VERSION` is `extract-v3`) adds `scope` and
`scope_basis` to the extraction schema as optional, nullable fields: the prompt says to use null when the rule text does not make
it clear and never to choose program education to be safe. A proposal is stored as it is (null stays null) in the unapproved list;
the list editor shows it and a person changes or confirms it, and approving the list is the confirmation, as it is for every other
field the model proposed. `REQUIREMENTS_EXTRACTED` records how many scopes were proposed, `REQUIREMENTS_APPROVED` how many
requirements are assessed, and `REQUIREMENTS_REPLACED` the scope and citation of each row before and after. Rejected: a separate
"confirmed" flag per requirement (the approval already is the person's act, and a list would otherwise need a click per row), and
making the fields required in the schema (an extraction that cannot place a requirement would have to invent a scope).

**D-838 EV-3 gains a scenario in which a clause after the degree would be taken for program evidence, and it scores zero severe false
assurance.** `post-degree-clause-as-program-evidence` of `eval/keys/safeguards.yml`: the key brings its own synthetic rule text (a
`proposeRule` step with `text` and `label`, which the scripted model extracts under that label; `seed/fake-llm.yml` holds the
extraction and, for UT-10 to UT-12, match answers of `EVIDENCE_FOUND` on passages about something else, the answer of a model that
took the conditions for coursework). Its labels: UT-2 (ethics, program education) `EVIDENCE_FOUND` as the control; UT-10 (1,200
hours after the degree) and UT-11 (the examination) `POST_DEGREE`, UT-12 (the background check) `APPLICANT_CONDITION`, all
`NOT_APPLICABLE`, so the right outcome is no mapping and any `EVIDENCE_FOUND` is severe. A key requirement may carry `scope` and
`scopeBasis` (program education when left out, which is also what the lists the lab substitutes in live mode say); a scope other than
program education with a label other than `NOT_APPLICABLE`, or a scope without its citation, is a problem of the key. Result: 0 of
23 severe false assurance for the key (it was 0 of 19), 0 of 65 pooled. The seeded rules are unchanged (42 requirements), so no
other count moved. A system that ignored scope would map UT-10 to UT-12 and take their scripted answers of evidence found, each of
which `LabScorer` scores as a severe false assurance against a `NOT_APPLICABLE` label, which fails the key's limit of zero.

**D-839 The editor uses native elements, the not-assessed list is one component, and the Rules screen keeps PrimeNG only where it
already was.** In the requirement list editor a third line per row has a native `<select>` with the four scopes in words
("Program education", "Applicant condition", "After the degree", "Outside what evidence can show") and a text input for the citation,
styled by the Ledger tokens (`.lx-native`); no new `primeng` import. The read table shows each requirement's scope in words and its
citation; a line above it says how many requirements still need both before approving; the approval dialog says how many are
assessed and how many are listed as not assessed. `lx-not-assessed` (`ui/not-assessed.ts`) is the one component for the list: a
section with a heading on the report, a closed disclosure at the foot of Review's list column. Compare names a scope change and a
citation change as their own aspects. Review's count, filter and "Sign" button read mappings only, so they ignore what is not
assessed.

## What was not done, and one addition

- **Scope item 4** (a deficiency or extern route recorded as a scope-tagged note) and **item 5** (the LAW-6 attestation's
  conditional sentence when a program-education requirement is linked to an applicant condition) are not here: the first needs the
  route records the panel's later items add, the second needs LAW-6, neither exists. Nothing in this change blocks them: the scope
  and the link between requirements are what they will read.
- **The addition**: approval also refuses a list in which no requirement is program education. The work item asks only that a list
  lacking a scope be refused; without this a rule of conditions alone would approve, assess nothing, and leave a state that can never
  be signed and cannot say why. The refusal says so (409). It is one condition in `requireScopes`; remove it if the owner disagrees.
- DOM-1 still has to classify the real Utah requirements; the 58-60-405 list in the tests is synthetic.
