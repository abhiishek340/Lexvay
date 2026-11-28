### AC-3 — Public catalog feasibility: proposed academic facts with citations (D-606 to D-615)

Context: master prompt M4. Can a public university catalog feed the pathway model (AC-1) without manual data entry, and what can
it not provide? Evidence class: fixtures, local runs. No university or other host was fetched by hand, by a test or by a script;
no model is called by the reader; no paid service was used. Every fixture is invented and opens with "SYNTHETIC FIXTURE: not the
text of any university catalog"; no real catalog text is committed. No dependency was added (nothing to record in D-002).

**D-606 — `CatalogProfile` mirrors RG-3's `SourceProfile`, because their inputs differ.** When this item was written RG-3 was
on `origin/rg-utah-sources` and `SourceProfile` was not on `main`; RG-3 has merged since (before this item), and the choice below
stands: its interface takes a URL and fetched pages, so it is not reused. Its shape is a `name()` that is stored with what the profile made
(the baseline label there, `parser_version` here), a `handles(...)` that decides by what the input is, and a method that reads
the stored text. This item mirrors that shape in `com.lexvay.catalog` and does not import from `com.lexvay.rule.source.profile`:
`CatalogProfile.handles(Document)` decides by document kind (a profile for URLs makes no sense for a stored document) and
`profile(List<DocumentPage>)` reads the stored pages. `CatalogProfiles.select` picks the first handling profile in a fixed order and
refuses a kind nobody handles with 400. There is one profile today, `ModernCatalogProfile` (label `modern-catalog-1`), for
`DEGREE_PLAN` and `HANDBOOK` documents. The two interfaces are not merged because their inputs differ (a URL and fetched pages,
against a stored document); unifying the name and the selection is a small follow-up for the orchestrator. Rejected: reading `SYLLABUS` and `ACCREDITATION` documents too (they are course or accreditor documents; a
syllabus is already linked to its course version).

**D-607 — What the reader reads, as a grammar over cells.** A page becomes a stream of cells: its lines, cut at tabs and bars.
That is how both layouts arrive: a text layer puts a table row on a line, a web page puts every cell on a line of its own
(`HtmlText`). `CatalogReader` reads:
- A **course row**: a code (`COUN 601`, `COUN601`; two to five capitals and three or four digits), a title in the code's cell or the
  next, and credits in the title's cell with a unit ("3 credits", "3 cr", "(3)") or in the cell after it. A number that merely ends a
  title is not credits ("Research Methods 3"), and a row without credits gives no fact. Titles must start with a capital or a digit
  and have at most 200 characters.
- A **section**: a heading starting "Required" or "Core" makes the rows after it required courses; "Choose 2 of the following",
  "Select two courses from the following", "Choose at least 6 credits from the following" open a group whose rows are its members;
  any other line closes the section, so a row under no heading is read for nothing (rule 4: when the page does not say, no guess).
  A group that asks for more courses than the page lists is not proposed (the page was read incompletely).
- A **description**: under a course heading outside the two sections, after the credits and lines of metadata, the first paragraph
  that is a whole sentence of at least five words, up to six lines, at most 2 000 characters; a "Description:" label is removed.
- **Program statements**, on the text of the page: "Total credits: 60", "The program requires a total of 60 ... credit hours", "60
  credit hours are required for graduation"; "Practicum: 100 hours", "a 100 clock hour practicum", "600 hours of supervised
  internship". "3 credit hours of practicum" is credits, not hours, and is not read. A range ("60-63", "100 to 150") gives no fact.
What a page states twice is proposed once per page (same kind and payload). The reader is a pure function of the stored pages:
the same pages give the same candidates in the same order (`CatalogProfileTest`).
Known limits, which AC-3b would measure on a real page: a table with a column between the title and the credits (a prerequisite
column) gives no credits; a prerequisite cell that holds a course code breaks the row after it; web catalogs that show credits as
"3.0 hrs" are not read.

**D-608 — One number parser, no arithmetic, ranges stay ranges.** `CatalogNumbers` is the only place that turns text into
numbers: a number (at most two decimals, thousands commas), a range written with a dash, an en or em dash or "to", and a count
as digits or a word (one to twelve). It never adds, averages or rounds. Credits are limited to below 1 000 (the column is
`numeric(5,2)`), hours to below 100 000. A range is a `Quantity(min, max)`; a single number has both equal. Numbers are
`BigDecimal` all the way to the database and back (JSON numbers, no floating point). The reader compares counts only to refuse an
incomplete group, and never sums credits; totals are for the rules engine (rule 3).

**D-609 — Every proposal's quote is verified in code against the stored page (rule 2), and a reading is stored once.** The
reader returns candidates with a page number and an exact quote; `ProposalVerifier` finds each quote with `QuoteVerifier` in the
stored text of that page and stores the verifier's own exact text and offsets, not the reader's. A candidate whose quote is not
found, or whose page does not exist, is dropped and counted (`dropped` in the audit entry). `academic_proposal` has
`UNIQUE (document_id, parser_version, kind, page_number, char_start, char_end)`, so a retried job, or asking again, stores
nothing new and a later parser version adds rows beside the earlier ones (rule 5). Its foreign key
`(document_id, page_number)` to `document_page` means a proposal cannot point at a page that does not exist. All three tables are
append-only with `forbid_change()` and have forced row-level security (V033).

**D-610 — Accepting applies the fact through the existing services, in the decision's own transaction.** `ProposalApplier`:
- `REQUIRED_COURSE`: `CourseService.create` (required, so it joins "Required courses" as for any new course, D-588).
- `CHOICE_GROUP`: missing members through `CourseService.create` (not required, `GroupPlacement.NONE`), then `PathwayService.add`
  with the proposal's quote as the group's citation, which verifies it again. The group's catalog year is the program's.
- Totals and hours: `ProgramFactService.create`, which verifies the quote again.
- `COURSE_DESCRIPTION`: nothing is created; the accepted proposal is the evidence (the manifest counts it).
An entity that already exists is never changed: the same content is `MATCHED` and nothing is written; different content is a 409 that names
the conflict and rolls the whole decision back. Conflicts: same code and other credits, or credits not recorded; a credits range
that does not include the recorded credits; a current program fact with another value; a group in force with exactly the same
courses (a second one would ask a graduate for the same thing twice). Filling in credits that are not recorded would be a new
course version (and a change event that reopens determinations), which is a person's act, so it is refused rather than done.
**A credits range is never narrowed**: the course is created with its credits not recorded, and the manifest then lists it.
**The credit unit is the person's**: the catalog does not state semester or quarter credits in a table, so the decision may carry
`creditUnit` (default `SEMESTER`, as `CreateCourseRequest` already defaults). The spec did not say what to do with a range or a unit;
these are this item's choices for the orchestrator to confirm.

**D-611 — The link from an entity back to its proposal is a table.** The spec says the created entity links back to the proposal.
Courses, groups and facts are append-only tables owned by earlier items, and one decision can create several entities (a group and
its members). `academic_proposal_entity (proposal_id, entity_kind, entity_id, outcome)` records every entity a decision created
(`CREATED`) or found already saying the same (`MATCHED`), append-only, with forced row-level security. This adds a third table to
the two the spec names. It has no index on the entity, because nothing reads from the entity side yet; a screen that does
adds one. The decision also lists them in its audit entry. `academic_proposal_decision` has the proposal id as its key, so a
proposal is decided once, and a rejection needs a reason (a database check, with `coalesce` so a missing reason cannot slip past it).

**D-612 — The manifest lists gaps in evidence, computed on every read.** `GET /programs/{id}/evidence-manifest` reads, in one
read-only transaction and one connection (`ReadPathConnectionsTest`), the program, the approved rule version in force for each
target state (the one `ProgramOverviewService` uses), their requirements (one statement), the current program facts, the pathway
and one statement over the stored documents. An entry has a kind, an optional subject (a course code or a group label), a reason
and the requirements it blocks (jurisdiction, ref, title); an entry that blocks nothing is not listed. Kinds: `CATALOG_YEAR` (no
page of any document of the program contains the catalog year as typed; blocks all requirements), `PROGRAM_TOTAL_CREDITS`,
`PRACTICUM_HOURS`, `INTERNSHIP_HOURS` (no current program fact; blocks the requirements with that numeric field),
`SUPERVISION_POLICY` (no handbook page contains "supervis"; blocks the supervised-hours requirements), `COURSE_DESCRIPTION` (a course
of an `ALL_OF` group of the program's catalog year with neither a syllabus nor an accepted description; blocks the subject
requirements), `COURSE_CREDITS` (a course of such a group with credits not recorded) and `GROUP_MINIMUM` (a choice group without
its minimum), the last two blocking the total-credits requirements. "Required" means a member of an `ALL_OF` group, not the
`required` flag, which D-591 says no code decides on. The text matches are string searches, not judgements: a catalog year written
"2026-2027" is not found, and the manifest says what it searched for. Its words state absences ("records no", "is not recorded")
and never a verdict about the program (rule 1; `ForbiddenWordsTest` and a test that scans a manifest).

**D-613 — API, roles, audit.** `POST /programs/{id}/catalog-documents/{documentId}/propose` (administrator, reviewer) checks
program, document, kind and that the text has been read (409 otherwise), queues `PROPOSE_ACADEMIC_FACTS` and answers 202 with the
job. The job is audited `ACADEMIC_FACTS_PROPOSED` with the asking person as actor, the job id, program, parser version, number
stored and number dropped. `GET /programs/{id}/proposals` is one statement (index `academic_proposal_program_idx`, checked by
`IndexUsageTest`) for every signed-in role. `POST /proposals/{id}/decision` (administrator, reviewer) is audited
`ACADEMIC_PROPOSAL_DECIDED` with the decision, the reason and what it made. Both mutating endpoints are in `Rule9_AuditCoverageTest`,
`InputValidationTableTest` has rows for all four endpoints, and `audit-sentence.ts` words both actions and the job failure. A
contributor and a signer may read but not propose or decide: deciding what the program records is the reviewer's act, as
recording a pathway group is a contributor's or administrator's. (The spec lists ADMIN and REVIEWER.)

**D-614 — Tests.** `CatalogProfileTest` (a table, a choose-count block, a choose-credits block, a range kept as a range, a missing
credits column, rows in a text layer, a number that only ends a title, hours against credit hours, ranges of hours, rows under no
heading, an incomplete group), `ProposalVerifierTest` (every candidate of every fixture is found at its offsets; a forged quote and a
missing page are dropped and counted), `ProposalApiTest` (what is stored and audited, nothing applied without a decision, accept for
every kind, the conflicts, the reject path, one decision, roles, the refusals), `EvidenceManifestApiTest` (before and after, per
entry, no verdict words), `Rule5_ProposalImmutabilityTest`, `Rule7_ProposalIsolationTest`, rows in `InputValidationTableTest`,
`Rule9_AuditCoverageTest` and `ReadPathConnectionsTest`, a candidate and a volume in `IndexUsageTest`. No test touches the network
or needs a key.

**D-615 — What this does not establish.** It does not show that a real catalog can be read: the layouts are the ones a modern
catalog is believed to use, written down as invented fixtures. AC-3b (blocked: needs founder approval for live fetches) would run
the reader on real pages and say how much of each program it reads, and what the manifest then lists. Until then the claim is only
that the reader, the proposals, the review and the manifest work on pages shaped like that, and that what it cannot read gives no
fact rather than a wrong one. Not done, on purpose: a screen (the API is for the next UX item), reading PDFs with a table layout
beyond what the text layer gives, units other than the person's choice, course prerequisites, and any link to a university site.
