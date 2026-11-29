# PRIV-1: deterministic student-data screening and quarantine

Branch `priv-content-screen`. Decisions D-784 to D-791 are in `docs/decisions/PRIV-1.md`.

## What was built

- `PrivacyScreen` (one class, no model): seven rules, codes in `ScreenCode`, false positives per rule in D-786.
- `V037__document_privacy.sql`: `document_privacy_event`, `tenant_privacy_setting` and `document_attestation`, all append-only
  (`forbid_change()`) with forced row-level security.
- `DocumentPrivacy`: the one SQL predicate for "held". Used by search (both statements), the evaluation baseline's corpus,
  the evidence-manifest checks, the change-event flag and the package's quotes; `PrivacyRepository.held` runs it for
  citations, the catalog reader and the page and file endpoints.
- `IngestDocumentHandler` screens in its own transaction, for uploads and for the documents of an academic export alike.
- `ReviewService` and `EvidenceRequestService` refuse a note or a comment that looks like student data (400, rule codes).
- Upload attestation (`attested`), `PrivacyController` (settings, confirm clean, withdraw), all audited and listed in
  `Rule9_AuditCoverageTest` and `audit-sentence.ts`.
- Documents step: held documents in words, Confirm clean and Withdraw for an administrator, the attestation checkbox, the
  notice (`lx-curriculum-notice`) on upload, on the evidence response and on academic source setup.

## Tests added

`PrivacyScreenTest` (every rule, what passes, the fictional corpus), `Rule8_ContentScreenTest` (planted fixtures, search,
the model's prompts, decisions, access, notes, attestation), `PrivacyApiTest`, `ExportedPrivacyTest`,
`Rule5_PrivacyImmutabilityTest`, `Rule7_PrivacyIsolationTest`, rows in `InputValidationTableTest`, three entries in
`Rule9_AuditCoverageTest`, `core/privacy.spec.ts`, cases in `setup-model.spec.ts`, `document-groups.spec.ts` and
`audit-sentence.spec.ts`, and `e2e/privacy.spec.ts` (axe on every state) plus the notice and attestation in the setup,
evidence-request and academic specs.

## Not done

- No settings screen: an administrator sets the masks and staff domains through `PUT /api/v1/privacy/settings`.
- A change of settings does not screen documents already stored.
- The export's sync report cannot carry the flag (the documents are read after the sync); the audit entry and the list do.
- PRIV-2a (a hold on a document that is already clean or cited, 409 on packages, reopening a determination) is separate.
