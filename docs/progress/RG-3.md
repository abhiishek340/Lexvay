## RG-3 — Utah official-source adapter (PR to be numbered)

Branch `rg-utah-sources`. Evidence class: fixtures, local runs (synthetic pages through the test fetcher, `FakeLlmClient`;
no network, no paid service, no Utah host or any other fetched). Decisions: `docs/decisions/RG-3.md` (D-576 to D-585).

## Done
- Source profiles in `com.lexvay.rule.source.profile`: `SourceProfile`, `Profiled`, `DateHint`, `SourceProfiles` (the
  address decides, fixed order), `UtahCodeSectionProfile`, `UtahAdminRuleProfile`, `UtahBulletinFilingProfile` and the
  generic fallback. They strip page furniture, find identifiers and the source's own version label, read dates only from
  words on the page, and the bulletin maps its notice type to a suggested status.
- `CheckRuleSourceHandler` hashes the operative text, so furniture no longer counts as a change; a source whose baseline
  another profile made is re-baselined once, without a draft ("re-baselined (RG-3)").
- V030: `rule_source.baseline_profile`; `source_observation_hint` (append-only, forced RLS, indexed on the check); an index
  on `rule_source_check.rule_version_id`.
- Hints are re-verified against the stored text with the evidence quote verifier and dropped otherwise; the rule version
  view returns them as `datesProposed` from one statement for all versions; a reviewer accepts them through the existing
  status endpoint. A draft from a profiled source stays `UNKNOWN` with no dates.
- `seed/real/utah-cmhc/sources.json` (four sources, `UNREVIEWED`, no rule text) and `POST /api/v1/rule-sources/import`
  (ADMIN, idempotent, refused for a DEMO tenant, audited `RULE_SOURCES_IMPORTED` with count and file SHA-256).
- Frontend: only the audit sentence. Docs: OPERATIONS "Importing a real-data source registry", PERF.

## Tests
New: `UtahCodeSectionProfileTest`, `UtahAdminRuleProfileTest`, `UtahBulletinFilingProfileTest`, `DateHintsTest`,
`SourceProfilesTest`, `ObservationHintsTest`, `ObservationHintIndexTest`, `UtahSourceReplayTest` (with `SourceReplay` and
the fixtures in `src/test/resources/sources/utah`), `RuleSourceImportTest`, `Rule5_SourceObservationHintImmutabilityTest`,
`Rule7_SourceObservationHintIsolationTest`; rows in `InputValidationTableTest` and `Rule9_AuditCoverageTest`; the audit
sentence spec. Existing tests were adapted, none weakened: `CheckFinding` and the check handler take the new arguments.

## Remaining unknowns
- The live layouts of le.utah.gov, adminrules.utah.gov and the Bulletin are unconfirmed; the profiles are exercised on
  synthetic fixtures only. RG-3b (blocked: needs founder approval for live fetches) checks them.
- Most addresses in the registry are patterns; the State Bulletin source is the commerce.utah.gov upload directory, not a
  document. DOM-1 confirms or replaces each before any source is `PERMITTED`.
- No screen shows `datesProposed` yet (UX-1); it is API-only.
