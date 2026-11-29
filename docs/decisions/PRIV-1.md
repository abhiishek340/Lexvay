# PRIV-1: deterministic student-data screening and quarantine (D-784 to D-791)

Product rule 8 said "no student data" and was enforced on the schema only. PRIV-1 adds the content half: a document that
looks like a student's record is held before anything can read it, and a person decides. Nothing here uses a model.

## D-784: a document's privacy state is its newest event, appended, never changed

`document_privacy_event` (V037) holds `document_id`, `kind` (`SCREEN_FLAGGED`, `CONFIRMED_CLEAN`, `WITHDRAWN`), `reasons`
(rule codes only, never the matched text), `created_at` and `created_by` (null for the screen). It has forced row-level
security and the `forbid_change()` trigger (rule 5 and rule 7), and an index on `(document_id, seq DESC)` for the one read.
A document's state is its newest event by `seq`; no event means clean. A document is **held** when that event is
`SCREEN_FLAGGED` or `WITHDRAWN`.

Only the screen writes `SCREEN_FLAGGED`, once per document: a document that has any event is not screened again, so a
retried ingest job changes nothing and an administrator's decision is never overtaken. An administrator moves a flagged
document to `CONFIRMED_CLEAN` or `WITHDRAWN`, once; both are final (a second decision is 409). Reopening a document that is
clean, or holding one the screen passed, is PRIV-2a's privacy hold, a separate event type.

This withdrawal is a privacy withdrawal. It shares nothing with AC-2b's export tombstones (`academic_tombstone`): an export
withdraws a record the institution no longer offers, a privacy withdrawal removes a document that should never have come in.

**One predicate.** `DocumentPrivacy.held(alias)` and `released(alias)` are the only SQL that says "held". Search (both the
ranked page query and the BM25 statistics, so a held page cannot skew a score), the evaluation baseline's prompt corpus,
the evidence-manifest checks, the change-event "has a document" flag and the package's quotes use it. Citations
(`ProgramCitationService`), the catalog reader (`ProposalService`, `ProposeFactsHandler`) and the page and file endpoints ask
`PrivacyRepository.held`, which runs the same predicate. The setup pickers and the readiness checklist leave held documents
out.

## D-785: where the screen runs, and what an export reports

The screen runs inside `IngestDocumentHandler`'s transaction, after the pages are stored and before it commits, so no
reader sees the pages of a flagged document as released. It covers every document that is ingested: an upload and a document
of an academic export alike, because `DocumentApplier` stores through `DocumentService.store`, which enqueues the same ingest
job.

An export's sync finishes before its documents are read, so the sync report cannot carry the flag. The rest of the export
applies as before, and the flagged document is reported by id and rule codes in the audit entry `DOCUMENT_PRIVACY_FLAGGED`
(entity: the document) and in the Documents list, never by what matched (`ExportedPrivacyTest`).

A held document's pages and original file are read by an administrator only: for anyone else the page and file endpoints
answer 404. An administrator needs them to decide.

## D-786: the rules, in one class, `PrivacyScreen`

Each rule leans toward holding: a held document costs an administrator a click, a leaked record costs far more. The false
positives are the price, and each is listed.

| Code | Fires on | Known false positives |
| --- | --- | --- |
| `SSN_SHAPE` | `ddd-dd-dddd` or `ddd dd dddd` with a valid area, group and serial (not 000, 666, 9xx; group not 00; serial not 0000) | A part or form number of the same shape |
| `DATE_OF_BIRTH` | "DOB", "D.O.B.", "date of birth", "birth date" or "birthday" followed within 30 characters by a date; "born" followed by a date whose year is 1960 or later | A birth date of a living person who is not a student (an instructor's biography). Theorists born before 1960 do not fire. A two-digit year after "born" is not read |
| `STUDENT_ID_PATTERN` | A string of one of the tenant's student-ID masks (D-788) | A number of the same shape that is not an ID (a CRN, a course section) |
| `NON_STAFF_EMAIL` | An email address whose domain is neither one of the tenant's staff domains nor a subdomain of one | A site supervisor's or a guest speaker's address; every address while no staff domain is set |
| `ROSTER_HEADING` | A line of at most 80 characters made only of heading words (student, trainee, intern, supervisee, name, id, grade, gpa, hours, completed, logged, total, credits, score, date, site, supervisor) that holds a person column and a grade, GPA or hours-completed word; or a line that is a title such as "Course roster" or "Gradebook" | A blank grade-report or hours-completed template. A blank hour-log header ("Student Name, Date, Hours, Supervisor") does not fire, because it has no grade or hours-completed word |
| `SIGNED_EVALUATION_BLOCK` | "Evaluation of" followed by a given name from the list and a surname; or "signature" or "signed" followed by such a name and, within 60 characters, "date" with a date | A filled signature line for a member of staff (a signed policy page) |
| `MANY_PERSON_NAMES` | Three or more distinct names on a page that has a list word (teaching assistant, roster, cohort, enrolled, advisee, supervisee, trainee, intern, practicum student, class list), otherwise eight or more | A faculty directory, a bibliography that spells given names, a page of a handbook that names its committee |

Blank templates (`Signature: ________  Date: ________`) fire nothing. The seed, retrieval, sample-export and end-to-end
fixtures are tested to pass (`PrivacyScreenTest.theFictionalCorpusPasses`).

The rules read text only. They do not read a filename, a scanned page the OCR missed, or an image. A name written in a form
the rules do not know is not found: the screen is a net with a known mesh, not a determination that a document is clean.
That is why an administrator, not the screen, decides what stays (rule 1's spirit applied to privacy), and why the uploader
attests (D-790).

## D-787: personal names without a model

A name is a capitalised given name from `privacy/given-names.txt` (448 common given names, a list of words, not regulatory
content) followed by a capitalised surname, or "Surname, Given". A name led by a title (Dr., Prof., Mr., Ms., Mrs., Mx., Rev.)
or followed by a credential (Ph.D., Ed.D., Psy.D., LPC, LPCC, LMFT, LCSW, LMHC, LCMHC, NCC, M.D., M.A., M.S., M.Ed.) is a
member of staff and is not counted. A name whose given name is not on the list is not found. The thresholds of
`MANY_PERSON_NAMES` (3 near a list word, 8 anywhere) are the trade-off between catching a short TA list and holding every
faculty page; they are constants of the class and a decision to change them is a new decision.

## D-788: per-tenant settings, append-only, administrator only

`tenant_privacy_setting` (V037) holds `id_masks` (the column carries no "student" in its name, which `Rule8_NoStudentEntityTest` forbids) and `staff_email_domains`; the newest row is in force. No settings
mechanism existed. `GET` and `PUT /api/v1/privacy/settings` are ADMIN only; the change is audited
(`PRIVACY_SETTINGS_CHANGED`, with the before and after).

A student-ID mask is not a regular expression: `#` is a digit, `@` a letter, and every other character stands for itself
(`U#######`). It is 4 to 32 letters, digits, hyphens, `#` and `@`, with at least five digits. A mask cannot make the screen
slow, which an administrator-supplied regular expression could. A tenant with no mask has no student-ID rule; a tenant with no
staff domain holds every document that has an email address (fail closed). A change of settings does not screen the documents
already stored; screening is at ingest. There is no settings screen: an administrator sets them through the endpoint, and the
Documents step reads their effect.

## D-789: review notes and evidence comments

`ReviewService.review` (the note) and `EvidenceRequestService.respond` (the comment) run the screen on the text before
anything else is recorded. A hit is `IllegalArgumentException`, which the API answers as 400 with the rule codes in the
detail ("The note looks like it holds student data (SSN_SHAPE). Remove it and describe the document or the requirement
instead.") and never the matched text. `InputValidationTableTest` has a row for each. Other free text (a rejection reason, a
retirement reason) is not screened: the panel's scope is notes and comments. A note naming one student by name is not found:
a single name is not enough to fire `MANY_PERSON_NAMES`.

## D-790: the uploader's attestation and the notice

Every upload carries `attested=true` (a required boolean request part; absent, malformed or false is 400). The statement is
stored in the append-only `document_attestation` (one row per document, who and when). A document stored by an academic export
has none: nobody attested for it, and the export source is the institution's own.

The one-line notice, as the panel worded it, is "Curriculum documents only. Do not upload student work, evaluations, hour
logs or rosters." It is the `lx-curriculum-notice` component, shown in the Documents step, in the evidence-response drawer and in
the Add source dialog of academic sources. The attestation is a checkbox in the Documents step, asked again for each batch.

## D-791: administrator review in Program setup

The Documents step marks a held document with a line in words ("Held for privacy review: a roster or grade heading"), the
state "Held" or "Withdrawn", and, for an administrator, two text actions: Confirm clean and Withdraw, each naming its
document. Others see the line without the actions and cannot open the document. `POST /api/v1/documents/{id}/privacy/confirm-clean`
and `.../withdraw` are ADMIN only, 409 unless the screen holds the document, and audited (`DOCUMENT_PRIVACY_CONFIRMED_CLEAN`,
`DOCUMENT_PRIVACY_WITHDRAWN`, with the rule codes). All four new actions are in `Rule9_AuditCoverageTest` and
`audit-sentence.ts`. The new frontend code imports no `primeng`: it uses native elements and `lx-*` pieces. The Documents step
itself still imports PrimeNG for its pre-existing controls, which LIB-1 onwards replace.

Not done, by decision: the evidence package refuses nothing (PRIV-2a's 409 and its reopening of a determination), and a
held document that a mapping already cites is not reopened. Because the screen runs before a document can be searched or
cited, a document is never cited before it is held; the package's predicate is a guard for the day a hold arrives later.
