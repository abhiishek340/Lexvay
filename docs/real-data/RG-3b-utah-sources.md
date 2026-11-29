# RG-3b: the Utah official sources, read live on 2026-11-28

Evidence class: authorized real data, local run (D-720). Every address below was fetched by Lexvay's own monitor, once per
source, on a `LIVE` tenant of a local stack (slot 2, torn down afterwards), with `LEXVAY_MONITOR_CONTACT_URL` set. The
exceptions are named: a few single requests by hand, with the same identifying User-Agent, to read a page's structure or a
redirect, and the robots.txt and terms pages read through the assistant's web tools. Make no more requests than are needed:
a few dozen requests were made in all, on five hosts. No Utah text is in the repository: this file holds addresses, identifiers,
dates, counts and offsets, and the fixtures hold invented words. The times are UTC (the run was in the evening of 2026-11-28
Mountain time, so Lexvay's own "observed" dates say 2026-11-29).

## What robots.txt and the terms say

| Host | robots.txt | Terms of use |
|---|---|---|
| `le.utah.gov` | Disallows template, include, development, DynaBill and av paths only; not `/xcode/`. Crawl delay 10 s | Own terms (`/documents/disclaimer.htm`): personal copying allowed, commercial use of the information asks for attribution, nothing on automated access |
| `commerce.utah.gov` | Empty `Disallow` (everything allowed), crawl delay 10 s | `utah.gov/support/disclaimer.html`: viewing and copying unmodified pages allowed, nothing on automated access, a clause on abuse of the sites |
| `dopl.utah.gov` | 301 to `commerce.utah.gov/dopl/robots.txt`, which answers 404 (everything allowed) | as `commerce.utah.gov` |
| `adminrules.utah.gov` | 404 (everything allowed) | links to `utah.gov/support/disclaimer.html` |
| `rules.utah.gov` | Disallows `/wp-admin/` only, crawl delay 10 s | not needed: no source of this registry is on it |

Lexvay's per-host interval (30 s) is longer than every crawl delay. The registry file cannot say `PERMITTED` (D-581, D-724);
each entry records the finding and recommends `PERMITTED`, and an administrator did permit the five on the local tenant.
Nothing here is a legal opinion: the owner and DOM-1 read the terms, in particular the commercial-use sentence of the
legislature's site, against how Lexvay is used.

## The sources

Counts are those of a second, fresh run of all five sources with the fixed profiles (the first run is described where it differs). "Operative text" is what the
baseline hash is of.

### 1. Utah Code 58-60-405 (`STATUTE`)
- Address: `https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_2026050620260701.html`. Expected identifier `58-60-405`: found.
- The address RG-3 assumed, `.../58-60-S405.html`, answers 200 with a page of 26,654 bytes that is a shell: navigation, and a
  script that names the current version file (`versionDefault`, a list marked "Current Version") and loads it. Lexvay's check
  of it: `FETCH_FAILED`, "Document has no extractable text". The panel's finding that it "returns a shell" is confirmed.
- Versioned file: HTTP 200, HTML, text in the page (stored 4,625 characters on 2 pages). Outcome `CHANGED` (first check; it
  made the draft). Profile `utah-code-section-2`; operative text 4,125 characters, 67 lines; version label
  `2026050620260701` (the file name's suffix, never a date); identifiers 4: `58-60-405`, `63J-1-504`, `58-1-203`,
  `58-1-301.5`. One date hint: `EFFECTIVE` 2026-07-01, characters 387 to 405.
- Structure differences fixed: breadcrumb, heading, "previous section" / "next section" / "download options" lines above and
  below the section (the first run listed `58-60-404` and `58-60-406` as identifiers and would have read a renumbered
  neighbour as a change of the section); subsection markers on lines of their own (no effect on the profile).
- Not solved: the versioned file is pinned, so a new version of the section is not noticed (D-724; RG-3c).

### 2. Utah Administrative Code R156-60e (`ADMIN_RULE`): no source
- `https://adminrules.utah.gov/public/rule/R156-60e/Current%20Rules` answers 404 (the first run; the same through the
  assistant's web tool). A search engine still indexes that address, with a stale copy.
- The site that replaced it (a Next.js application: `/` and `/Code` answer 200) draws its rule lists with JavaScript; the HTML
  holds the menu and empty "Current Rules" and "Agencies" headings, no rule text and no address of a rule. No documented public
  interface was found, and none was guessed.
- Result: the registry has no entry for the codified rule. Profile `utah-admin-rule-2` has been run on invented text only.
  The claim in RG-3 that the board's R-numbered PDFs are rule text was wrong (source 4).

### 3. Proposed rule filing, December 2025 (`REGISTER`)
- Address: `https://commerce.utah.gov/wp-content/uploads/2025/12/proposed-rule-r156-60e-mental-health-professional-act-rule-57856.pdf`.
  HTTP 200, PDF, 25 pages with a text layer (88,860 characters). Outcome `CHANGED_QUEUED` (the section's draft was first).
- It is the agency's "Administrative Rule Analysis" form (title "NOTICE OF SUBSTANTIVE CHANGE", type of filing "Amendment",
  "Filing ID" still marked for office use) followed by the proposed text of the rule, with deletions in square brackets
  (`R156-60e-30[6]7.1`). Profile `utah-bulletin-filing-2`; operative text 86,836 characters, 1,235 lines; suggested status
  `PROPOSED`; no version label (no filing number on the form; the file name says 57856, the search results and the Bulletin 57656:
  unresolved); identifiers 35 (`R156-60e`, `R15-1`, `R156-60e-101.1`, `R156-1`, `R156-60e-102.1`, `R156-60e-307.1`, ...).
- No date hint, and that is correct. The first run produced two `EFFECTIVE` hints, both wrong: 2026-01-07 from the form's box
  "This rule change MAY become effective on", which says in its own note that it is not the effective date; and 2015-01-01
  from a standard the rule text incorporates.
- Other dates on the form that are not hints: the day comments are accepted until, the date the agency head signed.

### 4. Change in proposed rule, March 2026 (`REGISTER`)
- Address: `https://commerce.utah.gov/wp-content/uploads/2026/04/cpr-r156-60e-mental-health-professional-practice-act-rule-change-in-proposed-rule-oar-57656-march-2026.pdf`.
  HTTP 200, PDF, 23 pages (82,964 characters). Outcome `CHANGED_QUEUED`.
- The same form, type of filing "CPR (Change in Proposed Rule)", "Filing ID: 57656", "date of previous publication" 2025-12-01.
  Profile `utah-bulletin-filing-2`; operative text 81,035 characters, 1,147 lines; suggested status `PROPOSED`; version label
  `57656`; identifiers 37 (`Filing ID 57656`, `R156-60e`, `R156-60e-305.1`, `R156-60e-306.1`, ...). No date hint; the first
  run produced one wrong `EFFECTIVE` hint, 2026-05-22, from the "MAY become effective" box.

### 5. State Bulletin excerpt, June 2025 (`REGISTER`)
- Address: `https://commerce.utah.gov/wp-content/uploads/2025/07/R156-60e-Mental-Health-Professional-Practice-Act-Rule.pdf`.
  HTTP 200, PDF, 17 pages (75,144 characters). Outcome `CHANGED_QUEUED`.
- RG-3 and the registry took the file name for the rule itself, a copy on `dopl.utah.gov`. It is pages 62 to 78 of the Bulletin
  issue of 2025-06-15 (running head "NOTICES OF PROPOSED RULES" and the issue on every page): the filing that proposed the rule
  (type "New", Filing ID 57225), whose last lines are the first lines of another agency's filing (rule R477-8, Filing ID
  57205). It is not in-force text, and its dates are never effective dates. Profile `utah-bulletin-filing-2`: running heads are
  furniture, the text stops at the second form's title; operative text 71,851 characters, 913 lines; suggested `PROPOSED`;
  version label `57225`; identifiers 38 (`Filing ID 57225`, `R156-60e`, `R156-60a`, `R156-60b`, `R156-60d`, `R156-60e-101.1`, ...),
  none of the other agency's. No date hint.
- Redirects: `dopl.utah.gov/wp-content/uploads/...` answers 301 to `commerce.utah.gov/dopl/wp-content/uploads/...`, which answers
  301 to `http://commerce.utah.gov//wp-content/uploads/...` (insecure scheme, double slash), which serves the file. A source on
  `dopl.utah.gov` failed on its first check: "robots.txt of dopl.utah.gov could not be fetched: the address is on
  commerce.utah.gov, which is not one of the allowed hosts of this source" (D-571). The registry uses the final address, which
  needs no redirect.

### 6. DOPL licensing page, clinical mental health counselor (`BOARD_GUIDANCE`)
- Address: `https://commerce.utah.gov/dopl/clinical-mental-health-counseling/apply-for-a-license/clinical-mental-health-counselor/`
  (the address on `dopl.utah.gov` answers 301 to it). Expected identifier "Clinical Mental Health Counselor": found.
  HTTP 200, HTML, 1 page of 2,962 characters. Outcome `CHANGED_QUEUED`.
- RG-3 had the root `https://dopl.utah.gov/`; no licensing text is there. The page has a menu of about 35 links before its heading
  ("Apply for a ... License") and a translation widget (a "Translate" line and about ten single-arrow lines) at the end.
  Profile `utah-dopl-page-1` (new); operative text 2,023 characters, 20 lines; no identifier, label, hint or status.
  The generic profile would have hashed the menu: a new page in the menu would have been a change of the board's guidance.

## The first run against the second

| Source | First run (RG-3 profiles) | Second run (RG-3b profiles) |
|---|---|---|
| Code section, stable address | `FETCH_FAILED`, no text | not used |
| Code section, versioned file | identifiers 6, including the neighbours | identifiers 4, the neighbours are furniture |
| Proposed rule, December 2025 | 2 `EFFECTIVE` hints, both wrong | no hint |
| Change in proposed rule | 1 `EFFECTIVE` hint, wrong | no hint, status `PROPOSED`, label 57656 |
| Bulletin excerpt | the address on `dopl.utah.gov` failed at robots.txt; on `commerce.utah.gov`, running heads and a second agency's filing in the text | status `PROPOSED`, label 57225, running heads and the second filing out |
| DOPL page | generic: menu and widget in the hash | operative text from the heading |
| Rule at `adminrules.utah.gov` | `FETCH_FAILED`, HTTP 404 | not used |

## What DOM-1 must confirm

1. That the section file of 2026-07-01 is the version to monitor, and how the legislature wants its current version followed.
2. Whether the legislature's commercial-use sentence applies to Lexvay, and that each host's terms permit a weekly request.
3. That the filing numbers are right (57656 for the proposal of 2025-12-01; the file named 57856), that the March 2026 change is
   the last one filed, and whether a notice of effective date has been published (none was found, so the status of
   R156-60e on 2026-11-28 is not known to Lexvay; the section page shows the Code's version effective 2026-07-01, which says
   nothing about the rule).
4. That the form "Notice of Substantive Change" is the proposal stage, and that "CPR" is a change in a proposed rule (read from
   the forms, not from a rule of procedure).
5. The address and the date of the codified rule's current text, and the relationship of the DOPL copy to the Code.
6. That the DOPL page is the guidance page for this license type, and what the division wants done with it.

## What failed, and what is unknown

- The codified rule cannot be fetched by a monitor (source 2). Unknown: whether the site has a public data address.
- A new version of a Code section is not noticed by a pinned address; the stable address is a shell (source 1).
- No "Notice of Effective Date" and no five-year review was seen, so the profile for them is still written from assumption.
- The `rules.utah.gov` HTML filing pages (D-577) were not seen; the profile still handles them on its first layout.
- PDF extraction keeps hyphenated line breaks ("R156-60e-" at the end of a line, the number on the next); a citation split that way
  is not read as one identifier, so the lists above are lower bounds.
- The July 2025 address of the Bulletin excerpt, and two filing numbers, rest on file names and search results, not on a page
  that says so.
- The panel's reading that `dopl.utah.gov` redirects to `commerce.utah.gov//wp-content` is confirmed (source 5); whether the
  fetcher compares such a path to a prefix correctly was not run on a live address (a SEC-4 change for repeated slashes was not yet on main).
- The operative-text lengths, identifier counts and hint offsets were computed by running the committed profiles, in a throwaway
  program outside the application, on the documents the second run stored; the application's own checks of the same run
  agree on outcomes, version labels and the one stored hint.
