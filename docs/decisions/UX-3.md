### UX-3 — Catalog proposals and the missing-evidence list in v3 (D-694 to D-701)

Work item UX-3 in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges. No backend change.

**D-694 — "Catalog" is a step of its own, the fifth, between Documents and Program facts.** Decided by looking at both. As a
section of Documents it would follow the upload zone and a documents table that holds every course (sixteen sections on the
seeded program), so the proposals started a long scroll below the fold, and two tasks with different rhythms shared one panel:
filing documents, and weighing quoted facts one at a time. As a step it has its own line in the step list, with a status that
says what is left ("4 to decide", "9 decided", "Not read"), it is done once every proposal is decided, and it sits where its work
falls: after the documents it reads, before the facts and courses it may record. Its order inside: the catalog documents, the
proposed facts, then what the documents do not show yet. The catalog documents are the program's `DEGREE_PLAN` and `HANDBOOK`
documents that an export has not withdrawn (the kinds `ModernCatalogProfile` reads, D-606); Read catalog is offered once a
document's text is read. With none, the step says "No degree plan or handbook yet." with one action, Open Documents. Seven steps
renumber Program facts to 6 and Readiness to 7: `setup.spec.ts`'s step names change with them, and nothing else. `firstOpenStep`
is unchanged: reading a catalog is optional, so setup never opens on it.

**D-695 — A reading's counts come from its audit entry: the job's view carries no result (API gap, reported).** The spec's result
line, "N facts proposed, M dropped because their text could not be found", needs both numbers. `GET /jobs/{id}` returns status,
attempts and error only; the numbers exist in one place, the `ACADEMIC_FACTS_PROPOSED` audit entry the job writes (D-613: job id,
proposed, dropped). `GET /audit` is open to every signed-in role, so `CatalogApi.readingCounts` reads
`GET /audit?action=ACADEMIC_FACTS_PROPOSED&entityType=document&entityId=<document>&limit=20` once the job is DONE and takes the entry
with the job's id. No backend change was needed, but this reads a product result out of the audit trail; a `result` on the job
view (or a `GET /catalog-readings/{jobId}`) would be the honest seam, and the orchestrator may want one. If the entry is not found
the line says only "Read. What it found is listed below." Wording: none dropped is "9 facts proposed", one dropped is "… 1 dropped
because its text could not be found", nothing stored is "No new facts proposed" (true of a first reading that finds nothing and of a
second reading of the same pages, which stores nothing new, D-609). The poller is UX-1's and UX-2's `ui/pending.ts`: one interval
for the step while any reading is pending, every 2 s, a job's status as the marker (`settle` with DONE or FAILED as the result), and
after 60 s the row says "Still reading. Open this step again later to see what it found." A failed job's error is said in
`missing` on its row.

**D-696 — The fact in words, exactly as stated.** One function, `factText`, per kind: "60 credits in total", "100 practicum
hours", "600 internship hours" (not "Total credits: 60" under the heading "Total credits": the screenshots showed the heading's
words twice), "COUN 650 · Addictions Counseling · 3 credits", "Choose 1 of COUN 650, COUN 660", "Choose 6 credits
of COUN 645, COUN 650, COUN 655", "Description of COUN 601". A group's courses follow on their own lines, each with its credits or
"credits not stated", because accepting the group creates the courses it does not hold yet. A credits range is
"Credits: 3–4, not recorded until a person sets them" (an en dash, never an average or one end; accepting it records the course
with credits not set, D-610, and the manifest then lists the credits). Numbers are shown as JSON gives them, so a page's "3.0" reads
"3"; the quote beside it is the page's exact text. Nothing unverified is ever shown: the API drops a quote it cannot find (D-609).

**D-697 — Where a proposal stands: a mark and words, and a rejection is neutral.** "Proposed" is the quiet not-reviewed ring.
"Accepted by Dr. Priya Raman on 28 Nov 2026" is the accepted disc in `found`. A rejection is "Rejected by Dr. Priya Raman on
28 Nov 2026: <reason>" with the neutral outline square, the mark of something left out (as a withdrawal is): rejecting a proposed
fact is not missing evidence, so it never takes `missing`. The spec's form is "Rejected: <reason>"; the name and date were added so
both decisions read alike and say who decided (rule 9 in words). The date's spaces are no-break spaces, so "28 Nov 2026" never
breaks across the 272 px column. The mark and words are drawn with `MarkShapeIcon` rather than
`StatusMark`, whose words never wrap, because a reason can be long. An acceptance that found every record already saying the same
(`applied` all `MATCHED`) adds "Already recorded; nothing was added" in meta, so the row does not imply it recorded something.

**D-698 — One person, one fact; administrators and reviewers only.** Accept and Reject are on every undecided row and nowhere
else; there is no accept-all, and the Help ("Proposed fact") says so. They are small secondary buttons: a screen has one primary
action at most (DESIGN.md), and a list of forty primary buttons would shout. Each button's accessible name carries its fact
("Accept: 60 credits in total"). Who may act is `canActOnCatalog`: `ADMIN` and `REVIEWER`, as the server's `@PreAuthorize` has it;
`SessionService.canReview` includes signers and is not used. A contributor and a signer read the same lists and quotes with no
control. The decision sends no credit unit: the server's default, semester, is what a course added by hand gets too, and the
catalog states none (D-610).

**D-699 — Refusals stay where they happen and change nothing.** Accept's 409 (for example "COUN 602 is already in the program with
4 credits; this page says 3. Nothing was changed. …") is the server's sentence in `missing` under the row, and the row stays
Proposed: the list is not read again, as the spec says. Reject opens "Reject proposed fact" (`ui/form-dialog.css`, the dialog
footer under its hairline): the fact, then "Reason" (required, at most 500 characters, as the server's check and `@Size`), focused
on opening and after a refusal. A 400 about the reason stays in the dialog; any other refusal closes it and is said under the row,
like Accept's. Focus: after a decision the row's buttons are gone, so the focus moves to the words that now say where it stands
(`tabindex="-1"`, no ring drawn); a dialog closed without a decision returns it to the row's Reject. An acceptance reads again
only what it created: courses and the pathway for a course or group, the facts for a total or hours.

**D-700 — "What the documents do not show yet" lists gaps, never a verdict.** One hairline row per entry: kind and subject
("Course description · COUN 601"), the server's reason as a sentence, and "Needed for" with each blocked requirement as its ref and
title, linked to Review on that state and ref. A meta line says whose rules were read ("Approved rules of Utah", and "No approved
rules for …" for target states without one). Empty, it reads "Nothing missing for the approved requirements", plain `ink-2`, no
mark, no colour; with no approved rule at all it says "No target state has approved rules in force yet" instead, because "nothing
missing" would then be empty praise. The manifest is read when the step opens and again after each acceptance (a rejection changes
nothing it reads). Its words come from the server (D-612) and the templates are scanned by `ForbiddenWordsTest`.

**D-701 — Reuse and tests.** Review's evidence meta and quote rule moved, unchanged, into `ui/evidence-quote.css`, which Review's
evidence pane and the Catalog step both load, so a quote reads the same wherever a person weighs it. `documentKindLabel` moved
into `setup-model.ts` for the Documents and Catalog steps. The catalog endpoints live in `core/catalog-api.ts`, loaded with setup's
chunk. In the end-to-end suite, `tabTo`, `expectNoSidewaysScroll`, `signInAs` and `openSetupStep` moved from `academic.spec.ts`
into `support.ts` for `catalog.spec.ts`; the project order is setup, catalog, academic, so the footer check in `academic.spec.ts`
opens Reject (with its reason's message showing) on the proposal the catalog spec leaves undecided. Unit tests
(`catalog-model.spec.ts`) cover the wording per kind, the range, the grouping, the decision states, the roles, the catalog
documents, the reason and the reading's line. The end-to-end test uploads AC-3's synthetic degree plan
(`e2e/fixtures/catalog-degree-plan.txt`, a copy of `backend/src/test/resources/catalog/degree-plan.txt`), reads it, accepts a
course and sees it in Courses, accepts the total and sees it leave the missing list, gets a 409 inline, rejects with a reason and
accepts by keyboard as a reviewer, checks 400 px and the dark theme with axe, and finds no control for a contributor.
