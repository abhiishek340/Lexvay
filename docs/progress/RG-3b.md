# RG-3b progress: the Utah adapter against the real public sources

Branch `rg-utah-live`. Decisions D-721 to D-725 in `docs/decisions/RG-3b.md`; the findings per source in
`docs/real-data/RG-3b-utah-sources.md`. Evidence class: authorized real data, local run (D-720). No cost: no paid service,
no model call, no cloud resource. No migration.

## Done

- **Sources verified live** (robots.txt and terms read per host; each address fetched): the registry is five entries, each with
  a verified `accessNote` and `provenance` and a recommendation of `PERMITTED` (the file stays `UNREVIEWED`: an import cannot
  permit, D-581). Dropped: the Code section's stable address (a script shell), the `adminrules.utah.gov` address (404; the
  site is drawn by JavaScript), the `commerce.utah.gov` directory, the DOPL root. Added: the section's versioned file, the
  proposed rule filing, the change in proposed rule, the Bulletin excerpt of June 2025 (not rule text), the DOPL licensing
  page on its real host.
- **Run on a LIVE tenant on slot 2** (PostgreSQL 5435, backend 8083, torn down afterwards): the registry imported through
  `POST /rule-sources/import`, the five sources permitted through the governance request, one "Check now" each. First run with
  the RG-3 profiles, second run with the fixed ones.
- **Profile fixes**, each with a test on invented fixtures that copy the real structure: Code section furniture (neighbour
  links, download options); the agency's form and the Bulletin excerpt (start and end, running heads, "Filing ID"); no date from
  "MAY become effective on"; dates read only from the form, not from the rule text it proposes; decimal section numbers and
  bracketed deletions; the DOPL licensing page profile (new); DOPL R-numbered PDFs are not rule text. Profile names move to
  `utah-code-section-2`, `utah-admin-rule-2`, `utah-bulletin-filing-2`, `utah-dopl-page-1`, so existing baselines are re-made once.
- The three bugs the panel queued as LAW-1 (decimal section numbers, the filing pattern, "may become effective") are fixed here
  because they blocked reading the real filings.

## Tests

`make backend-test` after the last change: see the pull request. Unit tests of the profiles ran first on their own; the
fixtures are in `backend/src/test/resources/sources/utah/`.

## Open

DOM-1's list is in `docs/real-data/RG-3b-utah-sources.md`. Proposed: RG-3c, follow the current version of a Code section
from the script of the stable address, and find a public address for the codified rule.
