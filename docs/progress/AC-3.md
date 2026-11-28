## AC-3 — Public catalog feasibility: proposed academic facts with citations (PR to be numbered)

Branch `ac-catalog-proposals`. Evidence class: fixtures, local runs (invented catalog pages, `FakeLlmClient`, no network, no paid
service, no university host or any other fetched, no model in the reader). Decisions: `docs/decisions/AC-3.md` (D-606 to D-615).

## Done
- `com.lexvay.catalog`: `CatalogProfile` (mirrors RG-3's `SourceProfile`, which has not merged, D-606), `CatalogProfiles`,
  `ModernCatalogProfile` (`modern-catalog-1`), `CatalogReader` (rows, "required" and "choose" sections, descriptions),
  `ProgramStatements` (total credits, practicum and internship hours), `CatalogNumbers` (the one number parser, ranges kept).
- `ProposalVerifier`: every quote is found by `QuoteVerifier` in the stored page, or the proposal is dropped and counted (rule 2).
- V033: `academic_proposal`, `academic_proposal_decision`, `academic_proposal_entity` (append-only, forced RLS), index
  `academic_proposal_program_idx`.
- API: `POST /programs/{id}/catalog-documents/{documentId}/propose` (job `PROPOSE_ACADEMIC_FACTS`, audited
  `ACADEMIC_FACTS_PROPOSED`), `GET /programs/{id}/proposals`, `POST /proposals/{id}/decision` (audited
  `ACADEMIC_PROPOSAL_DECIDED`; accepting goes through `CourseService`, `PathwayService`, `ProgramFactService`; conflicts are 409
  and change nothing), `GET /programs/{id}/evidence-manifest` (computed per read, never stored).
- `RuleVersionRepository.requirementsOf` (one statement for several versions). Audit sentences in the frontend. OPERATIONS
  "Proposing academic facts from a catalog".

## Tests
New: `CatalogProfileTest`, `ProposalVerifierTest`, `ProposalApiTest`, `EvidenceManifestApiTest`,
`Rule5_ProposalImmutabilityTest`, `Rule7_ProposalIsolationTest`; rows in `InputValidationTableTest`, `Rule9_AuditCoverageTest`,
`ReadPathConnectionsTest`; a candidate and a volume in `IndexUsageTest`; rows in `audit-sentence.spec.ts`. Fixtures in
`backend/src/test/resources/catalog/`, each opening "SYNTHETIC FIXTURE: not the text of any university catalog".
Results (run on this machine, 2026-11-28):
- `make backend-test`: exit 0, Tests run: 1872, Failures: 0, Errors: 0.
- `make frontend-test`: exit 0, 55 files, 454 tests passed.
- `./mvnw test -Dgroups=perf -DexcludedGroups=none -Djacoco.skip=true -Dtest=IndexUsageTest`: exit 0, 1 test, 0 failures; the
  planner chooses `academic_proposal_program_idx` for the proposals list.
- `LEXVAY_E2E_SLOT=7 make e2e`: exit 0, 62 passed, 8 skipped. Earlier runs on this checkout failed two tests of
  `e2e/rules.spec.ts` (the New rule version dialog closed under the test); they also failed with a no-op comment as the only
  change to the frontend and passed once `frontend/.angular/cache` (a stale Angular dev-server cache left by switching between
  branches on this machine) was deleted, so they are not caused by this item.

## Remaining unknowns
- Whether a real catalog can be read this way is unknown. The layouts are invented; AC-3b (blocked: needs founder approval for
  live fetches) measures it.
- Choices the spec did not make, for the orchestrator (D-610, D-611): a credits range creates a course with credits not
  recorded; the credit unit is the person's, default `SEMESTER`; a third table links entities back; differing credits or facts
  are a 409 and never a new version.
- No screen yet; the API is what a later UX item builds on.
- The migration is V033: RG-3 (V030), AC-2b (V031) and AC-1b (V032) merge first, as the orchestrator decided.
