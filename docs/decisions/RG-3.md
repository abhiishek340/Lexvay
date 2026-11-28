### RG-3 — Utah official-source adapter (D-576 to D-585)

Context: master prompt M3 step 3. The governed registry of RG-2 becomes the first real pathway's sources, so that each
one yields operative text, identifiers and proposed legal dates a reviewer can accept, without anyone fetching a Utah
server before the founder approves it. Evidence class: fixtures and local runs. No Utah host, and no other, was fetched
by hand, by a test or by a script; no paid service was used; no Utah text is committed.

## D-576 The four sources, and what is and is not known about their addresses
The orchestrator found the addresses by web search on 2026-11-28. `seed/real/utah-cmhc/sources.json` records them as
facts about where the law is published, not as regulatory content, and each says so in its `provenance` and its
`accessNote`. What was seen and what is a pattern:
- Utah Code 58-60-405 (`STATUTE`, host `le.utah.gov`, prefix `/xcode/Title58/Chapter60/`, identifier `58-60-405`): the
  address `.../58-60-S405.html` is the usual current-version pattern and was not seen in a result. The versioned file
  `C58-60-S405_2026050620260701.html` was seen; the meaning of the two dates in its name is not asserted anywhere.
- R156-60e (`ADMIN_RULE`, host `adminrules.utah.gov`, prefix `/public/rule/R156-60e/`, identifier `R156-60e`): the
  address is a pattern. A DOPL copy of the rule was seen and is named in the provenance, but it is not the source address
  and its host is not allowed.
- State Bulletin filings (`REGISTER`): no stable index address can be justified from the facts found (filing pages of
  the form `rules.utah.gov/publicat/bulletin/<year>/<yyyymmdd>/<file no>.htm` were seen, and proposed-rule PDFs under
  `commerce.utah.gov/wp-content/uploads/`, and filing 57656 was mentioned for R156-60e). So the source is the
  commerce.utah.gov proposed-rule location, `https://commerce.utah.gov/wp-content/uploads/`, a directory and not a
  document; both hosts and both prefixes are allowed. The provenance says plainly that it is a pattern and that a check
  of that address is not expected to read a filing. DOM-1 replaces it with the address of each filing.
- DOPL licensing page (`BOARD_GUIDANCE`, host `dopl.utah.gov`): the root `https://dopl.utah.gov/` with prefix `/` and
  identifier `Clinical Mental Health Counselor`. No deeper path is guessed.
All four are `UNREVIEWED` with an `accessNote` that says DOM-1 must confirm the address before the source can be
`PERMITTED`. The file holds no rule text, which `RuleSourceImportTest` checks by field names and sizes.

## D-577 The address chooses the profile; a profile owns its baseline
`SourceProfiles` picks the first profile whose `handles(URI)` matches host and path, in the fixed order Utah Code,
administrative rule, State Bulletin, generic. There is no per-source column. Decided by address (host lower-cased, path
normalised so `/xcode/../bills/` is not in `/xcode/`):
- `UtahCodeSectionProfile`: `le.utah.gov`, `/xcode/` (HTML and the PDF twin).
- `UtahAdminRuleProfile`: `adminrules.utah.gov`, and `dopl.utah.gov` PDFs whose file name starts with an R number
  (`/.../r156-....pdf`); the rest of the DOPL site stays generic.
- `UtahBulletinFilingProfile`: `rules.utah.gov/publicat/bulletin/` and `commerce.utah.gov/wp-content/uploads/`.
- `GenericPageProfile`: everything else; its operative text is the whole extracted text, so its hash is the hash that was
  always made and nothing is re-baselined.
Operative text is the lines from the first line of the rule or notice (the section heading or an "Effective" or
"Repealed" line; the rule number; the DAR file number or notice type) to the end, without furniture. Furniture is a
line that is entirely one of: skip links, back to top, home, search, menu, print, share, contact, site map, privacy,
terms, accessibility, disclaimer, a copyright line, "Last updated/modified", "Page generated", "Printed", PDF page
numbers. A line is removed only when it is wholly one of these, so rule text is never trimmed. `HtmlText` already drops
the `nav`, `header` and `footer` elements; the profiles remove what sits in other elements and what PDFs repeat.
The baseline hash is the hash of the operative text with white space collapsed. `rule_source.baseline_profile` (V030,
default `GENERIC`) names the profile whose text the stored hash is of; `CheckRuleSourceHandler` re-baselines a source
whose baseline was made by another profile, once: outcome `UNCHANGED`, detail "re-baselined (RG-3)", the hash and the
profile name move, no document, no draft. Profile names carry a number (`utah-code-section-1`), so changing what a
profile strips later re-baselines the sources it reads the same way. Two interpretations to report:
- `SourceProfile` also has `name()`, and `profile(URI, List<ExtractedPage>)` also takes the observation date. The spec's
  "IN_FORCE when the stated date is on or before the observation date" needs it, and a clock inside the profile would be
  read a few milliseconds after `observed_at`.
- The profile layouts (where the text starts, what is furniture, the label phrases) were written from the structure the
  spec describes and are exercised only on synthetic fixtures. They are unconfirmed against the live pages, which nobody
  has fetched (RG-3b). A layout that differs can leave furniture the profile does not know in the text (a spurious
  change) or start the text at a later line than it should (a change in the lines before it goes unseen); the first
  checks of a permitted source must be read against the page by a person.

## D-578 Dates the page states are proposals with a verified quote
`DateHints` reads a label followed by a date from the operative lines: "Effective" or "Effective Date:" (EFFECTIVE),
"Repealed" (REPEALED), "Published" or "Publication Date:" (PUBLISHED), "Adopted" or "Date of Adoption:" (ADOPTED), each
optionally with "on" and a colon. "Repealed effective <date>" is a repeal, not an effective date. Dates are `M/d/yyyy`,
`yyyy-MM-dd` or `Month d, yyyy`; a date that does not exist gives no hint. Nothing is read from an address or a file
name or from the fetch date: the date pair of a versioned `le.utah.gov` file name is kept only as the version label.
Each hint carries the exact quote and its offsets in the stored document (its pages joined by a newline, D-041).
The offsets are document-wide, not per page, because the spec's `source_observation_hint` has no page column and a
document offset is unambiguous; a page is found from the page offsets already stored.
Rule 2: the profile locates a quote with `QuoteVerifier.find`, and then `CheckRuleSourceHandler` re-verifies every hint
against the text read back from the stored document, with the same verifier: the quote must be found at the offsets the
hint claims and be the exact text. A hint that fails is dropped and logged (kind and offsets only), never stored.
Storage is V030 `source_observation_hint`: append-only (`forbid_change()`), forced RLS like `rule_source_check`, indexed
on `rule_source_check_id`. `suggested_status` and `version_key` are those of the whole observation and repeat on each of
its rows; so a suggested status is stored only with a hint that supports it, and an observation that states no date
stores none, which is intended. Hints are never `effective_from`: a draft from a profiled source is `legal_status
UNKNOWN` with no dates (RG-1, tested), and the monitor never records a status.
The rule version view gains `datesProposed`: one entry per observation that stated a date, oldest first, the one that made
the draft (`queued` false) and each queued change (`queued` true, its `checkId` that of the queued observation), each
with `versionKey`, `suggestedStatus` and its dates. Each date carries `datesBasis`, the quote and the address of the
source in the form a reviewer would record. The reviewer accepts through the unchanged `POST /rule-versions/{id}/status`
(tested), which is where the dates become the version's own.
State Bulletin suggestions: "Proposed Rule" and "Change in Proposed Rule" suggest `PROPOSED`; "Notice of Effective Date"
suggests `FINAL_NOT_EFFECTIVE`, or `IN_FORCE` when the first effective date it states is not after the observation day,
and `FINAL_NOT_EFFECTIVE` when it states none; a five-year review or any other notice, or a page that names no notice
type on a line of its own, suggests none.

## D-579 Fixtures and the replay harness
The fixtures are in `backend/src/test/resources/sources/utah/`. Each reproduces the layout of its source with invented
words, and its body opens with "SYNTHETIC FIXTURE: not the text of any Utah law": a Code section (with its furniture, a
version with different furniture, one without a date, a repealed one), an R156 rule page with its KEY and authorizing
lines, bulletin filings of the three notice types and a five-year review, a challenge page, and a page that is not the
rule. Their dates are in 2099, so they are always in the future. Identifiers in them (`58-60-405`, `R156-60e`,
`DAR File No. 99999`) are numbers of the kind the profiles read, not text.
`SourceReplay` serves a scripted sequence at one address (a version, a 304, a block page, a 503 with `Retry-After`), one
step per check, and the test drives the real job after each step through the API and `JobRepository`. Deviation to
report: the spec says the replay serves from "the loopback server". It serves through the test fetcher instead
(`FakeHttpFetcher`, the seam every database test already uses), which opens no socket at all, so no Utah host is
reachable even in principle, and the address of the source can be the Utah address that the profile is chosen by (a
loopback address would select the generic profile, which is the one thing these tests must not do). The real HTTP client
against a loopback server stays covered by `JdkHttpFetcherTest` (RG-2).

## D-580 What a check says about what it read
For a changed observation the check's detail now ends with the source's version label and the first eight identifiers
it found ("Source version label: 99999. Identifiers: DAR File No. 99999, R156-60e."), so a reviewer reading the checks
sees them without a new screen. A source with no profile adds nothing, so its details are as before.

## D-581 Importing a registry
`POST /api/v1/rule-sources/import` (ADMIN) takes the file as the body. `RuleSourceImportService` parses it, checks every
entry with the rules of the API's own requests (`CreateRuleSourceRequest`, `GovernanceRequest`, plus a non-blank
`accessNote` and `provenance`), requires `accessStatus` `UNREVIEWED` (a file cannot permit a source; a person does) and
the source's own address to be within its allowed hosts and paths, and only then refuses a `DEMO` tenant with 409
(MODE-1). Doing the cheap checks first keeps a malformed file a 400 for everyone. It is idempotent on (jurisdiction code,
address): `RuleSourceRepository.monitoredAmong` answers for all addresses in one statement, a source already monitored is
left untouched (an import never undoes a review), and the answer is the number created, the number already monitored and
the SHA-256 of the file's bytes. One bad entry, in the file or at insertion, refuses the whole file and rolls it back.
Sources are registered through the existing `RuleSourceService.register`, now with an overload that takes governance, so
each is audited `RULE_SOURCE_CREATED`; no host is resolved and no check is queued. The import itself is audited
`RULE_SOURCES_IMPORTED` (entity: the tenant) with `registry`, `count` created, `alreadyMonitored` and `sha256`. A file is
at most 256 KiB and 50 sources. `provenance` has no column: it is appended to the stored access note ("... Provenance:
..."), which a governance edit replaces when a person writes the review's finding; the file and its hash stay in the
repository and the audit trail. Added to `Rule9_AuditCoverageTest`, `InputValidationTableTest` and `audit-sentence.ts`.
`SourceGovernance.requireToAllow` is the check that `PUT .../governance` already made, now shared.

## D-582 No fetch, no check, no scheduling of imported sources
Imported sources are `UNREVIEWED`, so the scheduler's predicate (RG-2, `access_status = 'PERMITTED'`) never selects them
(`RuleSourceImportTest.theSchedulerSkipsTheImportedSources...`), and the import queues no job and makes no request
(`fetcher.requested()` is empty). This item adds no "Check now" against them.

## D-583 Migration V030
`baseline_profile` on `rule_source` (and the update trigger recreated with it, the pattern of V016 and V027),
`source_observation_hint` with its CHECKs (kind, a quote of 1 to 300 characters, offsets that span something, a status
from the legal statuses), forced RLS and `tenant_isolation`, `forbid_change()`, and two indexes: `source_observation_hint_check_idx`
and `rule_source_check_rule_version_idx` (partial, on the checks that carry a version). The migration is numbered V030, the next
free number on main at the time (V028 is EV-2's, V029 is AC-2's).

## D-584 One statement for the proposed dates
`SourceObservationHintRepository.forRuleVersions` reads the hints of every observation that made one of the given rule
versions or waits behind it in one statement (checks by `rule_version_id`, hints by check id, the version's address),
whether the call is for one version or for the whole list, so the list view stays at one more statement and not one per
version. `ObservationHintIndexTest` plans exactly that statement with sequential scans off and requires both indexes in
the plan. The seeded tenant has no hints, so the read endpoints measure as before (docs/PERF.md).

## D-585 Not in this item
Fetching any real page, a live replay of le.utah.gov's archived versions, and any committed Utah text are not done here
and need the founder's approval and DOM-1: RG-3b, blocked, needs founder approval for live fetches. Also open: a profile
for the DOPL licensing page and the BOARD_FORM class; the real layouts (D-577); promoting a queued observation to its
own draft (D-555); showing `datesProposed` on a screen (UX-1).
