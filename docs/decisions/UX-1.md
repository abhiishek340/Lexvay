# UX-1 — Source health, legal status and the change queue in v3 (D-631 to D-640)

**D-631 — Sources is the second view of the Rules workspace, with its own address and chunk.** `/programs/:id/rules/sources`
is a lazy route (`screens/rules/sources/sources.routes.ts`, chunk `sources-routes`) declared before the rules matcher,
which would otherwise read "sources" as a rule version id (`app.routes.spec.ts` proves the order). Both views keep the
title "Rules" and show the views as an underlined link row under it (`RulesViews`: Versions, Sources, `aria-current` on
the one shown), on the hairline where each view's content starts. Links rather than tabs: each view has its own address,
history entry and document title ("Rule sources · Lexvay"). The states are a filter tab row with counts above the table
("All states 1", then every target state in the program's order, then any other state that has a source), the shared
`StateTabs` with a plain count: `StateProgress.total` may now be null and the tab then shows "2" instead of "2 of 8". The
filter lives in `?state=CO`, so the overview's "Source stale" opens the view on its state. The filter row has no hairline
of its own; the table's header rule is the line under it. Rejected: two stacked hairline rows (views and states), which
read as three rules in 100 px; a state select in the title row (DESIGN.md filters are text tab rows).

**D-632 — One hairline table, grouped by state, the label as the disclosure; actions live in the open row.** Under "All
states" each state is a `tbody` under a meta heading row (`th scope="rowgroup"`), in the order of the state tabs; paused
sources come last in their group, each part by label (`groupSources`, `stateOrder` shared with the Versions list). The
label is a `button` with `aria-expanded` and a leading caret that turns down, so the label text aligns at 24 px with the
header "Source" and the detail below. Columns: label, host (Plex Mono, `target="_blank" rel="noopener noreferrer"` and
"(opens in a new tab)"), class, health, last check, next check. Check now, Pause or Resume and Edit governance are
secondary buttons at the top of the open row, not row actions: a row has one text action at most (DESIGN.md), and a
contributor's row has none. The open row shows governance (a definition list) beside the last 20 checks (a hairline
list), one column under 1024 px; under 720 px each source is a block (label, health, host and class, last and next).

**D-633 — The rule source calls load with the Sources chunk.** The six `/rule-sources` calls are `core/rule-sources-api.ts`
(`RuleSourcesApi`, as thin as `ApiService`, `providedIn: 'root'` but imported only by the Sources chunk), and the
problem-to-field lookup the four dialogs share is `core/problem-field.ts`, apart from `problem.ts` which the shell
imports. With both in `ApiService`/`problem.ts` the initial bundle grew by 1 037 bytes; now it grows by 435 bytes (main
582 341 to 582 776 raw: the route, `recordRuleStatus`, `ProgramContext.ruleStandings` and `stateOrder`), inside the
0.5 kB budget. `recordRuleStatus` stays in `ApiService` beside the other rule version calls.

**D-634 — Health is a mark and a word in found, missing or quiet, each with its own shape.** The spec's table, with the
shapes chosen so no two healths share one: Current a filled disc (`found`), Stale a dashed ring (quiet), Failing a filled
square with the count ("Failing, 4 in a row", `missing`), Blocked an outline square (`missing`), Suspect content a half
disc (`missing`), Not reviewed an outline ring (quiet). "Neutral ink-3" in the spec is StatusMark's `quiet` tone: an
ink-3 mark beside an ink-2 word, since ink-3 is never text. Blocked is `missing` as the spec says, where DESIGN.md's
mark table draws "Blocked" in ink-2; the roadmap is the higher source and a source the monitor may not read is something
a person must act on. The orchestrator accepted this, and DESIGN.md's mark table now says so beside "Blocked" (ink-2,
`missing` for a source the monitor may not read), so the two agree. Unit tests prove the words, the tones and that the
six shapes differ.

**D-635 — Outcome words, and where they show.** The spec's words for the enum names of `CheckOutcome.java`, which match
it, plus one the spec does not list: `DRAFT_EXISTS` (written before V025, still in old histories) reads "Changed while a
draft waited, not kept". "draft created" and "the waiting draft" link to the rule version the check made or waits
behind. The last check column shows the latest outcome's words before the relative time ("Could not fetch · Just now",
the absolute time in the `title`), because health alone can read "Current" after a failed check (D-640) and the spec's
own end-to-end step expects the row to end at "Could not fetch". For a failed fetch the HTTP status and the server's
detail sit behind one `<details>` disclosure in the open row ("Why the last check could not fetch"), the pattern of the
version's "Technical detail"; the screen's one Help affordance stays the "?" in the title row.

**D-636 — One poller for the screen.** Check now posts, then records a pending check (the source, the time of its latest
check when asked, a deadline 60 s on). While any is pending one interval re-reads `GET /rule-sources` every 2 s; each
answer settles the list (`settleChecks`, pure and unit-tested): a source whose latest check time changed (or that is
gone) is finished, one past its deadline has timed out and its row says "Still checking · Refresh", the rest wait. The
effect that owns the interval is torn down when nothing is pending and when the screen is destroyed. A source just added
is pending from the start, since its first check is queued with it. Check now stays enabled while a check runs (a
disabled button would drop keyboard focus); a second press is ignored and the row says "Checking".

**D-637 — The two source dialogs mirror the server's rules and put its refusals beside their field.** Edit governance is
a PrimeNG Dialog of selects and textareas, each list one entry per line (`parseLines`: lines trimmed, blanks dropped,
order kept). Before sending it checks what `GovernanceRequest` checks: at least one host, at most 20 entries a list, a
host without scheme, path or port, a path from "/", the length limits. The server's own refusals (the source's host or
path not allowed, an inactive owner) are matched to their field by their words (`GOVERNANCE_WORDS`), any other message
shows above the form. Owners are the tenant's active people (an administrator's `GET /users` says which). Focus returns
to the button that opened each dialog. The forms share `form-dialog.css` (the new-rule-version stylesheet, renamed).

**D-638 — Add source has no authority class: the API takes none (gap).** `CreateRuleSourceRequest` has state, license
type, label, URL and interval only; the server starts every source as class Other with its own host allowed and access
not reviewed, and only an administrator may change governance. A reviewer, who may add a source, could not set a class
at all, and setting it for an administrator would take a second request that can fail after the first succeeded. So the
dialog asks for what the endpoint takes, says under the address that "Allowed hosts start as this page's host", and the
class is set with Edit governance. Reported to the orchestrator as an API gap. A second gap shapes the end-to-end test:
`POST /rule-sources` resolves the host first (`SsrfGuard`), so `https://example.invalid/rules` is refused with "The host
example.invalid cannot be resolved" and no source is made. The test asserts that refusal, shown beside the address, and
runs the rest of the spec's steps (permit, check, pause, history, governance, audit) on the seeded Colorado source,
whose address is the same unresolvable host. The new row's 160 ms fade is in place but no seeded stack can show it.

**D-639 — The version's legal position, Record status and the change queue.** The one-line meta keeps state, license and
the Source link; the legal facts move to a definition list under it, short facts side by side, term over value: legal
status, effective from, effective to, published and adopted (only when set), text observed, then the source of the dates
on its own line in Source Serif 4. Every unknown value reads "Not recorded", and `UNKNOWN` reads "Not recorded", never
anything with "in force" (tested). Record status (REVIEWER, ADMIN; `canRecordStatus`) opens a Dialog that starts from
the current position: status, the four dates, the source of the dates, which is required once any date is set and an end
date must follow the start, as `LegalPosition` requires. It appends; nothing in the UI edits a status. The queued
observations replace the "N later changes" sentence with a hairline list "Changes kept behind this draft", oldest first:
"Observed <date time>", the hash's first 12 characters in Plex Mono, and "Stored text" linking the document's file. The
seeded stack cannot produce a queued observation offline, so the list is its own component (`ChangeQueue`) with a
component test that renders two observations, given newest first, in order with their hashes and links; it has no
end-to-end test or screenshot.

**D-640 — Overview notices, and the rule each state names.** `ProgramContext` keeps the overview's `rules` (it read and
dropped them before); `RuleStanding` gains `sourceNotice` in the model. Each state's Rules cell shows its notices as 12 px
meta lines under the version, a mark and the server's words: "No rule in force on <date>: the assessment does not run
for this state" (filled square, `missing`), "Upcoming from <date>" (ring with a dot, neutral) and "Source stale"
(dashed ring, neutral) linking to the state's sources. A row grows by 20 px a notice, on the 4 px grid; the overview's
spacing test now allows exactly that. The Rules cell now names the version in force today from the standing, not the
newest approved one: Colorado read "2026 revision 2" beside "Upcoming from 2027-01-01". Without a standing (none loaded)
it falls back to the newest approved as before. Observation for the orchestrator, not changed (no backend change): a
source's health counts from its creation until its first success, so a new source whose first check failed reads
"Current" for twice its interval; the row's outcome words (D-635) keep that honest.
