# LAW-3 progress

Branch `law-requirement-scope`. Decisions D-832 to D-839 in `docs/decisions/LAW-3.md`. Evidence class: fixtures and local runs; the
58-60-405 shape is synthetic. No cost: no paid service, no model call, no cloud resource. One migration, `V042` (V039 is SEC-5's,
V040 LAW-7's, V041 SEC-11's).

## Done

- **Storage.** `requirement.scope` and `scope_basis` (V042), backfilled to program education with the migration as its basis; locked
  with the list; approval refused with 409 without both on every requirement, and without a program-education requirement; a trigger
  repeats the first. `RequirementScope`, `Requirement.assessed()`, `RequirementDraft`, the list parser (optional `scope` and
  `scope_basis`, a blank citation is none), the repository, the audit entries.
- **Proposal.** `extract-v3` prompt and an optional pair in the extraction schema; the seed's and the end-to-end fake scripts carry
  program education for every seeded requirement.
- **What is assessed.** Only program education is mapped (`RunAssessmentHandler`, `RerunChangeHandler`), listed in the evidence manifest,
  and therefore on coverage and in the signing gate and READY_TO_SIGN; the database refuses a mapping for anything else.
- **Not assessed.** `NotAssessedRequirement` in the mappings read model, the report (section and header counts), `determination.json`
  of the package, and the package README. Compare names a scope or citation change.
- **EV-3.** Scenario `post-degree-clause-as-program-evidence`: 0 of 23 severe false assurance for the safeguards key.
- **Frontend.** Native scope select and citation input in the list editor, scope in the read table, a notice before approving, the
  approval dialog's counts, `lx-not-assessed` in Review (closed disclosure) and the report (section).

## Tests

Backend: `RequirementScopeApiTest` (approval refused without a scope, a citation or anything to assess; a 58-60-405-shaped list whose
examination, background check and 1,200 hours are `POST_DEGREE` gets no mapping, does not gate signing, is absent from coverage and the
manifest, is listed as not assessed and in the report; the versions hash; the database trigger; a re-run after a scope change),
`RequirementScopeBackfillTest`, `PackageNotAssessedTest`, parser, comparison and key tests, `Rule5_ApprovedRequirementsRejectEditsTest`
for the locked columns, `SafeguardsKeyTest`. The rule 8 schema test and the row-level-security tests are unchanged and pass.
Frontend unit: the editor's scope cells, the workspace's list, `isAssessed`; end to end: scope entry in the Rules flow and the listing
in Review and the report. `make backend-test`, `make frontend-test`, `make eval-lab` and `make e2e` after the last change: see the
pull request.

## Open

DOM-1 classifies the real Utah requirements. Scope items 4 (a scope-tagged note for a deficiency or extern route) and 5 (the LAW-6
attestation sentence) wait for the records they read (D-839, last section).
