# RG-3b decisions (D-721 to D-725)

Work item RG-3b in `docs/ROADMAP.md`: the Utah adapter of RG-3 (D-576 to D-585) met the real public Utah sources for the first
time, under the owner's approval of live public fetches (D-720). Evidence class: authorized real data, local run. What each
source returned, and what it left unknown, is in `docs/real-data/RG-3b-utah-sources.md`. No Utah text is committed: the repository
holds addresses, identifiers, dates and counts, and synthetic fixtures with invented words. Folded into `DECISIONS.md` by the
orchestrator when the item merges.

**D-721 RG-3 guessed four of its five layouts wrong, and the profiles now follow what was read on 2026-11-28.** What the
fixtures assumed and what the pages are:
- The Code section (`le.utah.gov`) has its text in the HTML, but the text begins after a breadcrumb, a heading, a link to the
  previous and the next section and a "Download Options" line, and ends with the same three lines again. The "Previous" and
  "Next" lines cite the neighbouring sections, so the identifiers of the page included `58-60-404` and `58-60-406`, and a
  renumbered neighbour would have been a change of the section. They are furniture now (`PageText`). Subsection markers
  "(1)" stand on lines of their own.
- The filings are not HTML pages on `rules.utah.gov` with a "DAR File No." line. They are PDFs on `commerce.utah.gov`: the
  agency's "Administrative Rule Analysis" form (title "NOTICE OF SUBSTANTIVE CHANGE", "TYPE OF FILING: Amendment" or "CPR
  (Change in Proposed Rule)", "Filing ID: <n>" or "OFFICE USE ONLY") followed by the proposed rule text, and an excerpt of the
  Bulletin issue with a running head on every page and the first lines of the next agency's form on its last.
- The DOPL licensing page moved to `commerce.utah.gov/dopl/`; its text follows a menu of links as long as the text.
Unchanged and still unseen: a "Notice of Effective Date" and a five-year review as a real document; the `rules.utah.gov` HTML
filing pages the profile was written for (D-577).

**D-722 The State Bulletin profile reads the agency's form (`utah-bulletin-filing-2`).** The text starts at the form's title and
stops where a second form's title begins; the running head of a Bulletin page ("NOTICES OF PROPOSED RULES", "<n> UTAH STATE
BULLETIN, <date>, Vol. <v>, No. <n>") is furniture, whatever the page number. "Filing ID: <n>" is a filing number, kept as
"Filing ID <n>" beside the "DAR File No. <n>" of the older pages, and it is the version label. "NOTICE OF SUBSTANTIVE CHANGE" and
"TYPE OF FILING: CPR (Change in Proposed Rule)" suggest PROPOSED; that the substantive-change form is the proposal is an
inference from the form's own comment period and "MAY become effective" box, for DOM-1 to confirm. Dates: the form's line "This
rule change MAY become effective on: <date>" is, in the form's own words, the day the agency expects and not the effective date,
so `DateHints` no longer reads it as EFFECTIVE (a lookbehind, like the one for "Repealed effective"); and only the lines of the
form, before the proposed rule text, are read for dates, because the rule text mentions the effective date of standards it
incorporates (a code of ethics "effective" on a stated day), which the first run read as an EFFECTIVE hint of the rule. A proposed rule therefore yields no date hint at all, and none of its dates can become an effective date. A
file under `/wp-content/uploads/` of `commerce.utah.gov` or `dopl.utah.gov` is a filing only when its name carries a rule number
(`proposed-rule-r156-60e-...`, `cpr-r156-60e-...`); application forms in the same folders are read as before.

**D-723 Identifiers, the licensing page, and the codified rule.** (1) A section number is `R156-60e-302.4`, with decimal parts;
the pattern cut it to `R156-60e-302`. In a proposed amendment a section number shows the digits it loses in brackets
(`R156-60e-30[6]7.1`); identifiers are read from the line with the bracketed deletions taken out, so the amended number is
found and `R156-60e-30` is not. (2) `UtahDoplPageProfile` (`utah-dopl-page-1`) reads the "Apply for a License" pages: the text
starts at the page's own heading, "Apply for a ... License" (not the menu's "Apply for a License"), and the translation widget
at the end ("Translate »" and its arrows) is furniture. It gives no identifier, label, hint or status. (3)
`adminrules.utah.gov` is not monitorable: the address RG-3 assumed answers 404, the site that replaced it draws its rule lists
with JavaScript, and a fetch returns a shell. The profile for it (`utah-admin-rule-2`) is kept for the day an address works, and
is not run on a real page; the claim that DOPL's R-numbered PDFs are rule text was wrong (they are Bulletin notices) and is
removed. The registry has no entry for the codified rule. Rejected: calling the site's data interface, which is not a
documented public address.

**D-724 The registry is five sources, each verified, and access is recorded as a finding, not as a status.** The file now holds
the section's versioned file (the stable address `.../58-60-S405.html` is a shell whose script names the current version file,
so the source is pinned to the version in force, and a new version is not detected: needs a way to follow the script's version
name, proposed as RG-3c), three filings on `commerce.utah.gov` (the proposed rule of December 2025, the change in proposed rule
of March 2026 and the State Bulletin excerpt of June 2025, class `REGISTER`) and the DOPL "Apply for a License" page. Each
entry's `accessNote` records robots.txt and terms as read and a recommendation of `PERMITTED`; the file still says
`UNREVIEWED`, because an import cannot permit a source (D-581) and the work item's wish to mark them in the file would have
weakened it. An administrator permits them with the governance request, which was done on the local tenant. The June 2025 file
is named like a copy of the rule on `dopl.utah.gov`; it is the Bulletin's notice of the proposal (Filing ID 57225), its class
is `REGISTER`, and its dates are never effective dates (D-722). `dopl.utah.gov` redirects every address to `commerce.utah.gov`,
through `commerce.utah.gov/dopl/` for pages and through `/dopl/wp-content/` and then a double-slash `http://commerce.utah.gov//wp-content/`
for files; the sources use the final host and path, which answer 200, and the source whose address was on `dopl.utah.gov` failed
honestly on the first hop: its robots.txt request was refused as leaving the host the source names (D-571).

**D-725 What the monitor can and cannot say after this item.** A first check of each permitted source reads, stores and drafts
(`CHANGED`, `CHANGED_QUEUED` behind the one draft that the first filing created for the jurisdiction and license type), with
identifiers and, for the section, one effective-date hint. It cannot yet: follow a new version of a section (D-724), read the
codified rule, tell a notice of effective date from a proposal (never seen), or read a filing that is only an HTML page. The
three profile bugs the expert panel listed (decimal section numbers, the filing pattern, "may become effective") blocked this
item's real run and are fixed here (D-722, D-723), ahead of LAW-1.
