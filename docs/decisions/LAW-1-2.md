# LAW-1 and LAW-2 decisions (D-800 to D-807), with RG-3c

Work items LAW-1 (the part RG-3b did not do), LAW-2 and RG-3c of `docs/PANEL-2026-11-28.md`. RG-3b (D-721 to D-725) had already
stopped a proposal's "MAY become effective" day from being read as an effective date, fixed decimal section numbers and the
`Filing ID` pattern, and corrected the registry's description of the June 2025 file; this item makes the day a hint of its own,
refuses it as an effective date, shows what a stale proposal needs, makes a source prove it shows operative text, adds the
instruments the pathway depends on, and lets the monitor follow the version of a Code section in force. Evidence class: fixtures
and local runs; the instruments added to the registry were read live on 2026-11-28 under D-720 (six requests to `le.utah.gov`, at
least twelve seconds apart, three to `www.ecfr.gov` through the assistant's web tool: its robots.txt, and two requests that were redirected to an access check). No law text is committed.
Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-800 The day an agency expects a proposed rule to take effect is its own kind of hint, and it is never an effective date.**
`HintKind.ANTICIPATED_EFFECTIVE` is read by `DateHints` before the `EFFECTIVE` label (which still skips "may become effective").
Its quote is the whole sentence, from "This rule change" when the line has it, with the note under it that says the day is not the
effective date when the next line is one, as long as the two fit the 300 characters the database keeps; otherwise the sentence
alone. It is stored (migration, `source_observation_hint_kind_check`), and `datesProposed` gives each date a `label`
(`HintKind.label()`): "Agency's anticipated date (not an effective date)", and a `datesBasis` of null, so nothing pre-fills a basis
from it. `POST /rule-versions/{id}/status` refuses an `effectiveFrom` equal to an anticipated day of that version with 409, unless an
`EFFECTIVE` hint of the same version states the same day (the notice of effective date that follows the proposal), so the one way
to record the day is the document that states it. The refusal is by the day, so a person who has another source for the same day
records the position after the notice is observed, which is the point. `UtahSourceReplayTest` lines that locked in the old
behaviour asserted the notice's `EFFECTIVE` hint, not the proposal's, so they stay; the proposal's observations now assert
`ANTICIPATED_EFFECTIVE` and no `EFFECTIVE`, and a new test records the refusal. Rejected: refusing every date a proposal states
(the publication date is a fact), and refusing at the database (the rule needs the observations, which are in other tables).

**D-801 A proposal that has waited long shows what to check, and the line is derived.** `RuleVersionView.attention` is "Check for
a notice of effective date or lapse (R15-4-5a)" for a version whose recorded legal status is `PROPOSED`, whose publication (the
version's `publishedAt`, else the earliest `PUBLISHED` hint of its observations) is 120 or more days before today, and none of
whose observations suggests `FINAL_NOT_EFFECTIVE` or `IN_FORCE` (a notice of effective date). It is computed on every read from
the position and the observations (`ProposedRuleDates`) and is stored nowhere, so it cannot go stale or be edited. The 120 days
and the citation are the panel's; DOM-1 confirms that a lapse is what R15-4-5a describes. Nothing in the UI shows it yet (UX-1).

**D-802 A source states what its operative text shows, and a text that does not is suspect, never unchanged.** Two columns on
`rule_source`, `operative_marker` (at most 200 characters) and `min_operative_chars`, both null for no check, in the governance
request, the registry file and the monitoring trigger's list of changeable columns. After the profile has separated the operative
text, `ContentValidator.operativeSuspicion` answers `SUSPECT_CONTENT` when the marker is not in it (white space collapsed) or it is
shorter than the minimum, before any hash is compared, so neither a draft nor a re-baseline nor `UNCHANGED` can come of a shell. A
governance request that leaves the two out keeps them (an empty marker and 0 remove them), the one exception to "nothing is
merged" (D-566), because the form of the governance screen predates them and an edit of the access note must not turn a safeguard
off. Set for the pathway from the pages as read: `(1)` and 1,500, 3,000, 400 and 500 characters for the four Code sections (the
operative texts read were 4,125, 9,885, 1,178 and 1,530); `R156-60e-101.1` or `R156-60e-305.1` and 35,000 to 40,000 for the three
filings (71,851 to 86,836); "Apply Online" and 1,000 for the licensing page (2,023). A minimum is about a third to a half of what
was read, so a section that is amended and shortened is read, and one that is replaced by an error page is not.

**D-803 The registry holds the instruments the pathway depends on, as unreviewed entries.** Utah Code 58-60-102, 58-60-106 and
58-60-117, each at its stable address, verified live (the shell names a version file in force, which answers 200 with the section
number, a subsection marker and its effective-date line). `AuthorityClass.FEDERAL` is new (migration, the class CHECK). The file
is nine entries; `RuleSourceImportTest` reads the classes, the marker and minimum of each, and its fields. The panel's R156-60e-102.4
and -302.4 are sections of the rule, which no fetchable address holds (D-723), so they are not entries; they are in the filings'
text. The note of every added entry says that the list is the panel's and that DOM-1 confirms it before an institution relies on it.

**D-804 34 CFR Part 668 is in the registry, recommended `RESTRICTED`.** `www.ecfr.gov` answers a request for the part's page, and for
its developer documentation, with a redirect to `unblock.federalregister.gov`, an access check, and its robots.txt disallows the
renderer and versioner API paths. The monitor does not pass an access check (RG-2), so the entry records that and a person enters
what applies by hand. A source belongs to a state, so it is attached to the Utah pathway (a federal jurisdiction would appear in
every state picker and needs its own decision, D-807). It has no marker or minimum: the page was never read.

**D-805 EV-3 gains "proposed rule counted as in force".** A safeguards scenario whose one rule version is a proposal that carries no legal
date, whose text says it MAY become effective on 2026-07-01 and that this is not the effective date, with the assessment date
after it (`anticipated` on the `proposeRule` step; schema, `AnswerKey.Step`, `ScenarioBuilder`). Approving it is refused (PROPOSED),
the assessment is refused (no rule in force), the two requirements are labelled `NOT_APPLICABLE`, and any `EVIDENCE_FOUND` would be a
severe false assurance. Severe false assurance is 0 of 17 for the key (was 0 of 15). The lab cannot run the monitor, so the refusal
of D-800 is tested by the replay of a filing, and this scenario measures that a proposal whose expected day has passed is not law.

**D-806 The monitor follows the version of a Code section in force (RG-3c).** The stable address of a section is a shell whose script
names the version file (`versionDefault`). `SourceProfile.currentVersion` reads it (`UtahCodeSectionProfile`: the stable file name
only, a name of the form `C<section>_<number>` with no path in it). In `CheckRuleSourceHandler`, a check of such a shell records
nothing, queues a `CHECK_RULE_SOURCE` job for the same source whose payload carries `followUrl`, and audits
`RULE_SOURCE_VERSION_FOLLOWED`; that job admits the host again (so the interval separates the requests, and the host is asked
politely however many sections a registry lists), fetches the file within the source's hosts and paths, and its check, hash, draft,
hints and detail are the source's. The draft names the stable address. A job for a followed file sends no conditions and stores no
validators: a validator of the file sent with the next request for the shell could answer 304 and hide a new version. A shell that
names no file is read as a page, and a source with a marker finds none (`SUSPECT_CONTENT`). One request more a check, and no
column. Rejected: two requests in one job (the interval, or a sleep in a worker, D-569), and a version column (the label of the
text read is already on the check's detail and in the hints).

**D-807 Not in this item.** The citation cross-check (every citation on an approved LIVE requirement has a registry source) waits for
LAW-5, which creates the citations. A federal jurisdiction. Showing `label`, `attention` and the anticipated date on a screen (UX-1);
the audit sentence of `RULE_SOURCE_VERSION_FOLLOWED` is the generic one until then. What a shell does when it lists several versions
(`versionArr` has one row for the sections read; a section with a pending future version was not seen). Whether `versionDefault`
is always the version in force: it is what the site shows by default.
