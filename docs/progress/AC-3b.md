# AC-3b progress: live catalog feasibility against the University of Utah's public pages

Branch `ac-catalog-live`. Decisions D-726 to D-730 in `docs/decisions/AC-3b.md`; the measurements in
`docs/real-data/AC-3b-utah-catalog.md`. Evidence class: authorized real data, local run (D-720). No cost: no paid service, no
model call, no cloud resource. No migration.

## Done

- **Sources found and recorded**: the department's requirements page (HTML), the catalog's program and course pages (Coursedog
  single-page app, server-rendered shell), the 2025-26 handbook (PDF). robots.txt read for both hosts; the university's
  disclaimer is silent on automated access.
- **Run on a LIVE tenant on slot 4** (PostgreSQL 5437, backend 8085, web 4304, the stack torn down afterwards): a program, four
  documents uploaded as a person would, "Read catalog" on each, the proposals looked at through the API and through the Catalog
  step of Program setup (UX-3). Nothing accepted.
- **First reading (`modern-catalog-1`)**: 0 courses, 0 groups, 3 totals, 3 practicum hours (wrong: a combined number) and 3
  descriptions (wrong: sentences after table rows). 0 dropped.
- **Reader fixes (`modern-catalog-2`)**, each with a test on invented fixtures that copy the real structure: credit groups from
  "<name> (N Hours Required)" headings; a group read in part is not proposed; two-word subjects; "=" and "hours of graduate
  work" for totals; combined practicum and internship hours give no fact; descriptions only from headings with proof, with a
  "Description" label line and up to twelve lines.
- **Second reading**: 4 groups, 5 totals (30 from the catalog; 60 from the department and the handbook), 1 description, 0
  dropped, no wrong fact found by reading each proposal against its page.
- **No JSON profile**: the catalog's API refuses a plain request and holds ids only (D-730).

## Tests

`CatalogProfileTest` (17 before, 30 now) and `ProposalVerifierTest` on the three new fixtures; `ProposalApiTest` expects the new
label. `make backend-test`: BUILD SUCCESS, 2083 tests, 0 failures, exit 0.

## Not done

- Per-course credits (sequence tables) and slash codes: an owner decision (D-729).
- A manifest observed on real data: it needs an approved Utah rule version (RG-3b, DOM-1).
- The other 18 course pages of the emphasis, and the handbook's own course table.
