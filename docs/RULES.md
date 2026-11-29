# Lexvay — Product rules and how each one is enforced

The nine product rules come from the specification (section 2). Each rule is enforced at the lowest
layer that can enforce it (database first, then service code, then the API, then the UI) and each has
at least one automated test that fails if the rule is broken. Test class names below are the contract:
when a milestone lands, these classes must exist and must be green.

Status column: `planned` until the milestone that builds it is done; then `enforced` with the milestone.

| # | Rule | Enforcement layers | Tests (class names) | Milestone | Status |
|---|---|---|---|---|---|
| 1 | The system never makes a determination. Only three proposed findings; only a human sets a confirmed gap; only a signer signs. | DB: `CHECK (finding IN ('EVIDENCE_FOUND','EVIDENCE_MISSING','AMBIGUOUS'))` on `mapping`. `GAP_CONFIRMED` exists only as a `review_event.kind`. Service: `LlmClient` output schema allows only the three values; anything else is rejected. API: `POST /programs/{id}/determinations` requires `SIGNER`. | `Rule1_FindingValuesTest` (DB rejects a fourth value; model output with `CONFIRMED_GAP` is rejected), `Rule1_OnlyHumansConfirmGapTest`, `Rule1_OnlySignerSignsTest` | 4, 5 | enforced since M5 (DB CHECK, matcher rejection, REOPENED system-only, SIGNER-only signing) |
| 2 | No evidence without a verified quote. | Service: `QuoteVerifier` runs on every `EVIDENCE_FOUND`/`AMBIGUOUS` proposal before persistence; failure → `EVIDENCE_MISSING`, rationale "No verifiable passage found". DB: `CHECK ((finding = 'EVIDENCE_MISSING') OR evidence_span_id IS NOT NULL)` on `mapping` for `method = 'MATCH'`; `evidence_span` has `CHECK (char_end > char_start)`. | `Rule2_QuoteVerifierTest` (exact, whitespace-variant, newline-wrapped, fabricated, empty, cross-page), `Rule2_FabricatedQuoteDiscardedTest` (scripted model returns a quote that is not in the document). A quote that verifies is still not evidence when it is text no person can see or text written to the model (SEC-11; see rule 4) | 4 | enforced since M4 |
| 3 | Numbers are checked by code. | Code: `RulesEngine` handles `NUMERIC` and `SUPERVISED_HOURS`; `LlmClient` is never called for those types. Architecture test: package `com.lexvay.assessment.rules` has no dependency on `com.lexvay.llm`. | `Rule3_RulesEngineTest` (operators, missing fact, calculation string), `Rule3_NoModelCallForNumericTest` (FakeLlmClient call counter stays at zero), `Rule3_ArchitectureTest` | 4 | enforced since M4 |
| 4 | When unsure, say ambiguous. | Code: a quote from a course that is not on every graduation path (or whose paths are not fully known) → forced `AMBIGUOUS` (AC-1, `PathwayCoverage`); a total of credits that differs from the pathway minimum → `AMBIGUOUS`; quote shorter than the configured minimum → `AMBIGUOUS`; a quote that touches text a person cannot see (white on white, invisible, tiny, off the page, painted over), that is addressed to the model or the reviewer, or that repeats the requirement → `AMBIGUOUS` (SEC-11); prompt instructs the model to prefer `AMBIGUOUS`. Eval: `make eval` fails if false `EVIDENCE_FOUND` rate exceeds `eval/thresholds.yml`. | `Rule4_ElectiveCourseForcesAmbiguousTest`, `PathwayAssessmentTest`, `Rule4_ThinQuoteForcesAmbiguousTest`, `Rule4_ModelBoundaryForcesAmbiguousTest`, `PdfTextLayerTest`, `InstructionShapedTextTest`, `MatchPromptTest`, the safeguards key, eval harness threshold check | 4, 9 | code guardrails enforced since M4; eval threshold gate in M9 |
| 5 | Nothing is overwritten. | DB: triggers reject `UPDATE`/`DELETE` on `document`, `document_page`, `rule_version`, `requirement` (after approval), `course_version`, `evidence_span`, `review_event`, `audit_log`, `llm_call`. `determination` allows an update to `status` only. Changes create new rows with `supersedes_id`. Service: `PUT /rule-versions/{id}/requirements` returns `409` once approved. | `Rule5_ImmutabilityTest` (one update and one delete attempt per protected table, each must fail), `Rule5_ApprovedRequirementsRejectEditsTest` (API `409` and trigger) | 1, 3, 5 | enforced since M5 (database triggers and CHECKs from M1, approved lists locked at the API from M3, no review after signing from M5) |
| 6 | A signed determination is locked and stores exact versions. | DB: `determination.rule_version_id`, `determination_course_version`, `determination_pathway_group` (AC-1b), `versions_hash NOT NULL`; trigger from rule 5. Service: hash computed from sorted ids at sign time; recomputation must match; signing refuses when the pathway groups changed since the assessment. | `Rule6_DeterminationLockTest`, `Rule6_VersionsHashTest`, `Rule6_PathwayLockTablesTest`, `PathwayDeterminationTest` | 5 | enforced since M5 |
| 7 | Tenants are isolated, in the database. | DB: `tenant_id` on every table except `jurisdiction`; `ENABLE` + `FORCE ROW LEVEL SECURITY`; policy `tenant_id = current_tenant()` for `USING` and `WITH CHECK`; `current_tenant()` returns NULL when the session setting is absent (fail closed); application role has `NOBYPASSRLS` and does not own the tables. Service: tenant set per connection from the authenticated user. | `Rule7_TenantIsolationApiTest` (tenant A cannot read or write B's rows through every GET/POST), `Rule7_TenantIsolationRepositoryTest` (direct repository calls), `Rule7_NoTenantFailsClosedTest`, `Rule7_EveryTableHasPolicyTest` (introspects `pg_policies`) | 1 | enforced since M1 |
| 8 | No student data. | Schema: no table or column whose name contains `student`. Documents are curriculum and rule text only. Content: a deterministic screen holds a document that looks like a student's record, out of search, prompts and packages, until an administrator decides (PRIV-1, D-784 to D-791); a review note or evidence comment that looks like one is refused with the rule code. | `Rule8_NoStudentEntityTest` (introspects `information_schema`), `Rule8_ContentScreenTest` (planted fixtures), `PrivacyScreenTest` (each rule) | 1 | enforced since M1; content screen PRIV-1 |
| 9 | Every action is audited. | Service: `AuditService.record` inside the same transaction as every mutation; worker actions audited with `user_id` null and job id in `detail`. Guard test: the set of mutating endpoints is compared with the declared audited set so a new endpoint fails the build until covered. | `Rule9_AuditCoverageTest`, per-endpoint audit assertions in each module's integration tests | 1 onward | enforced since M1 (guard test + per-endpoint assertions) |

## UI wording rule (specification section 9)

The words "compliant" and "meets requirements" never appear in the UI, including the signing dialog
(outcome labels are "Determined to meet", "Determined not to meet", "No determination made").

- Test: `ForbiddenWordsTest` scans every `frontend/src/**/*.html` and `*.ts` file, the backend Java
  sources and prompt resources, and the seed content; the frontend unit test `labels.spec.ts` and the
  end-to-end test check the rendered text as well. Enforced since M6.

## Fictional data rule (specification section 1)

Every seed rule set is labeled "Demo rule set" and every seed document carries
"Fictional. Prototype data." in its text. The demo tenant shows a permanent banner.

- Test: `SeedIsLabeledFictionalTest` (every rule version label starts with "Demo rule set", every seed PDF
  page 1 contains "Fictional. Prototype data.", every rule text says it is not the law of any state).
  Enforced since M6.
- E2E assertion: the banner is visible after sign-in (`.banner` contains "Fictional data"). Enforced since M6.

## Security hardening (WS-SEC, decisions D-090 to D-099)

Not product rules, but each has a test that fails when it breaks. Details in `DECISIONS.md` (D-090 to D-099).

| Control | Enforcement | Tests |
|---|---|---|
| Single sign-on, roles from the Lexvay database, 403 without an account or with an unverified email | Profile `oidc`: `OidcLogin`, `LexvayOidcUserService` | `OidcLoginTest`, `AuthTest.singleSignOnIsOffUnlessProfileOidcIsActive` |
| Rate limits: login 10/min per address, API 600/min and uploads 30/min per user, 429 with `Retry-After`, bounded bucket cache | `RateLimitFilter`, `lexvay.ratelimit.*` | `RateLimitFilterTest`, `RateLimitApiTest`, `ForwardedHeadersTest` |
| Security headers on every response, HSTS on secure requests; session cookie HttpOnly, SameSite=Lax, Secure by configuration | `SecurityHeadersFilter`, `application.yml` | `SecurityHeadersTest`, `SessionSecurityTest`, `SecureCookieTest` |
| Upload size (413), file type, DOCX zip bomb, PDF page cap (refused at upload, and again at ingest), file name | Multipart limit, `FileType`, `ContentLimits`, `DocumentService` | `UploadSizeLimitTest`, `DocumentUploadTest`, `ContentLimitsTest` |
| Malformed input is a 4xx problem detail, never a 500, on every endpoint | Bean validation, `ApiExceptionHandler` | `InputValidationTableTest` (fails when an endpoint has no row) |
| The session id changes at login (form and OIDC), login CSRF stays on | `SecurityConfig` | `SessionSecurityTest`, `OidcLoginTest`, `AuthTest` |

## Rule source monitoring (F12, decisions D-180 to D-189)

A fetched rule text is a proposal like any other: it becomes an unapproved draft and a person approves it (rules 1, 5, 6).

| Control | Enforcement | Tests |
|---|---|---|
| Nothing a check does can approve or alter a rule version; a changed page creates a new unapproved version that supersedes the approved one | `CheckRuleSourceHandler` creates versions only through `RuleVersionService`; `rule_version` triggers (V003) | `CheckRuleSourceTest` (`requirements_approved_at IS NULL` after every CHANGED run) |
| The server never connects to loopback, private, link-local, unique-local, multicast or other internal addresses, on any redirect hop | `SsrfGuard`, `JdkHttpFetcher` | `SsrfGuardTest`, `JdkHttpFetcherTest`, `RuleSourceApiTest` |
| Checks are append-only; a source changes only whether and when it is monitored (active flag, last check, hash, next check, failure count) | V011 triggers `forbid_change`, `restrict_update_to_columns` (recreated by V016) | `Rule5_RuleSourceImmutabilityTest` |
| Sources and checks are tenant-isolated; the scheduler's cross-tenant statement is the only use of the worker flag besides the poller | V011 policies | `Rule7_RuleSourceIsolationTest`, `RuleSourceEnqueueTest` |
| Every write is audited, including the system's checks | `RuleSourceService`, `CheckRuleSourceHandler` | `Rule9_AuditCoverageTest`, `RuleSourceApiTest`, `CheckRuleSourceTest` |

## Evidence packages (F15, decisions D-540 to D-549)

A package hands over what already exists; it decides nothing (rule 1) and adds no evidence that was not verified (rule 2).

| Control | Enforcement | Tests |
|---|---|---|
| Only a SIGNED determination with a ready report is packaged; a reopened one is refused | `PackageService.request` (409) | `PackageApiTest` |
| A package is finished once (QUEUED to READY or FAILED, setting only the file columns), is never deleted, and is READY only with its file, hash and size | V020 trigger `evidence_package_finish_once`, `forbid_change`, CHECK `evidence_package_file_iff_ready` | `Rule5_EvidencePackageImmutabilityTest` |
| Another tenant finds no package and cannot request one | V020 policy `tenant_isolation` | `PackageApiTest.anotherTenantFindsNothing` |
| Every entry is listed in `manifest.json` with its SHA-256; the stored ZIP's hash is recorded; a cited document whose bytes no longer match the hash recorded at upload fails the build | `PackageBuilder` | `PackageApiTest`, `PackageSeedTest` |
| The same inputs give the same bytes | `PackageZip`, `PackageEntries` | `PackageApiTest.buildingTwiceWithTheSameClockGivesTheSameBytes` |
| Request, completion and download are audited | `PackageService`, `BuildPackageHandler` | `Rule9_AuditCoverageTest`, `PackageApiTest` |
| The README inside the package contains no forbidden wording | `evidence-package/README.txt` | `ForbiddenWordsTest` |

## Academic exports (AC-2, decisions D-596 to D-605)

An export brings curriculum structure and documents in; it decides nothing (rule 1) and holds no student data (rule 8).

| Control | Enforcement | Tests |
|---|---|---|
| A manifest with a key that suggests student data (`student`, `grade`, `roster`, `enrol`, `ssn`, `dob`, `transcript`, any depth, any case) is refused whole, before the schema; any other unknown field is refused too | `ManifestParser`, `schemas/academic-export-v1.json` (`additionalProperties: false`) | `ManifestParserTest`, `AcademicSyncTest.aKeyThatSuggestsStudentDataRefusesTheWholeExport` |
| A file is used only when its SHA-256 equals the manifest's; a path leaves the export, a symbolic link on the way, a directory, a missing or an oversized file is refused | `DocumentApplier`, `ExportPaths`, `DropFolderConnector`, `SftpConnector` | `AcademicSyncTest`, `DropFolderConnectorTest`, `SftpSyncTest.aLinkInTheExportIsNotFollowed` |
| An SFTP server is trusted only by its pinned host key, checked before any credential is offered; the private key is never in the database | `PinnedHostKey`, `SftpConnector`, `academic_source` (no key column) | `SftpSyncTest.aHostKeyThatIsNotThePinnedOneIsRefusedBeforeAnyCredentialIsOffered` |
| An export is applied entirely or not at all, and the checkpoint moves only with the last write | `SyncAcademicSourceHandler` (the job's transaction) | `AcademicSyncTest.aFailureMidwayKeepsTheCheckpointAndTheRetryCompletes`, `theSameExportAgainIsANoOp` |
| Nothing is overwritten or deleted: a changed course or document is a new version, a changed group is retired and added again, a withdrawal is a tombstone, a full export that omits a record only reports it | `CourseApplier`, `GroupApplier`, `DocumentApplier`, `WithdrawalApplier`; V029 triggers | `AcademicSyncTest`, `Rule5_AcademicImmutabilityTest` |
| Only an administrator adds, changes or runs a source; where a source reads from never changes | `AcademicSourceController`, V029 trigger `academic_source_operation_only` | `AcademicSourceApiTest`, `Rule5_AcademicImmutabilityTest` |
| Sources, refs, tombstones and reports are tenant-isolated; the scheduler's cross-tenant statement is the only other use of the worker flag | V029 policies | `Rule7_AcademicIsolationTest`, `AcademicSourceEnqueueTest` |
| Every write is audited, including the system's sync and its failure | `AcademicSourceService`, `SyncAcademicSourceHandler`, the services an export calls | `Rule9_AuditCoverageTest`, `AcademicSourceApiTest`, `AcademicSyncTest` |
| A withdrawn course is never evidence and a pathway that withdrawals broke is never TRUE; a withdrawn program is not assessed; a withdrawn document is not read; signed determinations are untouched (AC-2b) | `DowngradeRule.withdrawnCourse`, `PathwayCoverage`, `AssessmentService.start`, `PostgresPassageSearch`, `RerunChangeHandler` | `ExportedAssessmentTest`, `WithdrawnEvidenceRerunTest`, `PathwayCoverageTest`, `LabServiceTest.aCourseWithdrawnByAnExportNeverRaisesSevereFalseAssurance` |
| A target state is added by an administrator, add-only, audited | `ProgramService.addJurisdiction` | `ProgramJurisdictionApiTest`, `Rule9_AuditCoverageTest` |
