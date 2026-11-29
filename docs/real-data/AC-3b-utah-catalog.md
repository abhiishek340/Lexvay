# AC-3b: can the University of Utah's public CMHC pages feed the catalog reader?

Evidence class: authorized real data, local run (owner approval of 2026-11-28, D-720). Run on 2026-11-28 against a `LIVE`
tenant on a local stack (slot 4: PostgreSQL 5437, backend 8085). No university text is committed: this file has course codes,
credit numbers and short headings only, and the test fixtures are invented with the "SYNTHETIC FIXTURE" header. Decisions are in
`docs/decisions/AC-3b.md` (D-726 to D-730). Nothing was accepted: this is a measurement, and no proposal was decided.

## Sources

| Source | URL (path) | Delivery | robots.txt |
|---|---|---|---|
| Department program requirements | `ed-psych.utah.edu/programs-and-degrees/clinical-mental-health-counseling/program-requirements.php` | Server-rendered HTML, 8 tables | Only `/_analytics/` is disallowed |
| Catalog program page, requirements tab | `catalog.utah.edu/programs/EDPSMED/program-requirements-xiA4n` | Server-rendered HTML shell of a single-page app (Coursedog, Nuxt); the requirement lists are not in the HTML | `Allow: /`, a sitemap |
| Catalog course page | `catalog.utah.edu/courses/2015441` (one course, EDPS 6010) | Server-rendered HTML | as above |
| Program handbook 2025-26 | `ed-psych.utah.edu/_resources/documents/programs/clinical-mental-health-counseling/cmhc-handbook-2025-26.pdf` | PDF, 43 pages, text layer | as above |

The catalog entry is for the Educational Psychology M.Ed.; Clinical Mental Health Counseling is one of five emphases of it. The
catalog's program record carries its own total credits ("30" for the degree) while the department's page and the handbook say 60
for this emphasis: the two sources disagree, and both are proposed so a person sees it.

Terms: the university's disclaimer page (`utah.edu/disclaimer`) does not address copying, reuse or automated access. It says the
information is offered as is, may change, and is not guaranteed. That is silence, not permission; the owner's approval and
robots.txt are what this run rests on.

### The catalog is a single-page app with a JSON API that Lexvay cannot call as itself

The catalog's pages load their requirement lists from `app.coursedog.com/api/v1/cm/utah_peoplesoft/programs?programGroupIds=EDPSMED&...`
(and a course search that returns every course of the university in one POST). One bare request to the program endpoint
answered 401 "Unauthenticated". The catalog's own page sends `Origin`, `Referer` and `X-Requested-With: catalog`; I did not copy
them, because that would pass Lexvay off as the university's page (D-730). The JSON that the browser received showed the shape: for
the CMHC emphasis, one `completedAllOf` rule with 19 course ids and a descriptive paragraph that says "60 hours", and the degree's
`programLengthValue` of 30. It holds ids, not codes or credits, so codes need a second, much larger call. A `CatalogProfile` for it
is not a clean addition (reasons and what an adapter needs: D-730), and no JSON fixture was built.

### Requests made (all public, none logged in)

`robots.txt` of two hosts; the department page; the catalog home page, program page, requirements tab and one course page (four
requests, three seconds apart); the Nuxt script that names the API base; one bare request to the API (401); the handbook PDF; the
disclaimer page. A headless browser opened the requirements tab once, to see what the page itself requests; that load made the
page's own calls (the API as a visitor, plus its analytics and error-reporting scripts). The pages were fetched with `curl`
and an honest user agent, not through Lexvay's own fetcher, which stores rule sources and cannot store a page as a program
document (a deviation from D-720's wording, reported in D-730). Each page was printed to PDF locally with the images and
scripts removed, because an upload accepts only PDF, DOCX and TXT: a person would do the same.

## What was proposed and dropped

Documents uploaded as a person would: the three web pages, printed to PDF, as degree plans; the handbook as a handbook; then "Read catalog" on each.

| Kind | Before (`modern-catalog-1`) | After (`modern-catalog-2`) |
|---|---|---|
| Required course | 0 | 0 |
| Choice group | 0 | 4 |
| Total credits | 3 (one from the catalog page: 30; two from the handbook: 60) | 5 (catalog 30; department 60; handbook 60 on three pages) |
| Practicum hours | 3 (all "800", all wrong: see below) | 0 |
| Internship hours | 0 | 0 |
| Course description | 3 (all wrong: see below) | 1 (EDPS 6010, from the catalog course page, 6 lines) |
| Dropped by the verifier | 0 | 0 |

Per document, after: department page 4 groups and 1 total; catalog program page 1 total (30); catalog course page 1
description; handbook 3 totals. Dropped counts are zero on both runs: every quote was found in its stored page. That is not
the same as every proposal being right, which is what the "before" column shows.

The 4 groups are the department's lists headed "Statistics and Research Design (3 Hours Required)" (1 course),
"Assessment and Measurement (6 Hours Required)" (2), "Developmental Theory (6 Hours Required)" (2) and "Human Diversity (3 Hours
Required)" (2); each is "at least N credits from these courses" with the members' credits not stated. Two more lists on the page,
"Counseling Theory and Practice (23 Hours)" (6 courses) and "PC Specialization Requirements (7 Hours)" (3 courses), are **not
proposed** (D-726): the first is split by a page break of the printed copy, the second by a wrapped title, and a group read in
part would say the wrong thing. A third heading ("Counseling Approaches") has no hours and gives nothing.

### What the first run got wrong (the fixes are tests)

- "Completed 800 hours Practicum & Internship" proposed as 800 practicum hours (three times). It is one number for both.
- Three course descriptions were sentences that stand after a table row ("EDPS 6960", "EDPS 6910" twice), not descriptions.
- "Total credits = 60", "a total of 60hours of graduate work" and "Completed 60 hours for the program" gave nothing, and a
  department written as "ED PS 6051" was not a course.
- On the course page nothing was read: the heading is "ED PS6010 - <title> (3 cr)" and the paragraph sits after a line that
  says "Description", after two lines of department and tab names.

## What the manifest says

The manifest of this run is empty and says "No approved rules for Utah": `GET /programs/{id}/evidence-manifest` lists gaps only
against approved rules in force, and this LIVE tenant has none (rule versions need a recorded dates basis; that is RG-3b and
DOM-1, not this item). So no manifest line was observed. What it would list, read from its definitions (D-612) against what the
proposals hold, once a Utah rule with these requirements is approved and nothing is accepted:

| Manifest kind | What public data gives | Feasibility |
|---|---|---|
| `CATALOG_YEAR` | "2026-2027" is on the catalog page; the department's page has none | supplied by the catalog page only |
| `PROGRAM_TOTAL_CREDITS` | proposed, but 30 (catalog) against 60 (department, handbook) | a person must choose; the disagreement is the finding |
| `PRACTICUM_HOURS`, `INTERNSHIP_HOURS` | one combined "800" (350 direct service), never separate | not supplied: the sources never split the hours |
| `SUPERVISION_POLICY` | the handbook mentions supervision (its text contains the word) | present, as a string match, not a judgement |
| `COURSE_DESCRIPTION` | one course page read (EDPS 6010) | every required course without a description stays listed until its course page is read: one request each |
| `COURSE_CREDITS` | every credit is in a sequence table that is not read (D-729); the lists carry none | not supplied by the reader today |
| `GROUP_MINIMUM` | 4 minimums proposed (hours); no "choose n" counts | supplied as hours, not as counts |

## Fixes made

All in `com.lexvay.catalog`, label `modern-catalog-2`, each with a test in `CatalogProfileTest` on the new synthetic fixtures
`department-requirements.html`, `handbook-text-layer.txt` and `catalog-course-page.html` (invented courses, the real structure):
hours headings become credit groups; a group read in part is not proposed; a two-word subject is one subject; equals sign and
"hours of graduate work" for totals; combined practicum and internship hours give no fact; descriptions only from headings, with
credits or a "Description" label, up to twelve lines.

## Limits and unknowns

- **One program, one run.** A different university, or this one next year, may be laid out otherwise. The reader is now
  measured on one real site, not shown to work in general.
- **Reading "hours" as credits** is an assumption of this catalog's wording (D-727). A person sees the quote.
- **Per-course credits are not obtained from public pages** because they sit in tables the reader does not read as required
  (D-729): an owner decision. Slash codes ("EDPS 6360/61", "2/1") and a day column between title and credits remain unread.
- **Printing to PDF changes the page**: two groups were lost to a page break and a wrapped title that the original HTML may
  not have. The loss is a refusal to guess, not a wrong fact, but it is a loss, and a person uploading the printed page gets it.
- **A page is read alone.** A list that continues on the next page is not proposed (D-726).
- **Not checked by a qualified person.** Whether the four groups mean what the department means (an "all of these" list reads as
  "6 credits from these two" only because the credits are not stated) needs the program director; DOM-1 stays open.
- **Course pages**: one of 19 emphasis courses was read, to see the format. The rest are one request each.
- **The API**: whether the university would allow a documented use of its Coursedog API is a question for the university, not
  something this run can answer.
- **No manifest was observed** (above); the table is derived from its definitions.
