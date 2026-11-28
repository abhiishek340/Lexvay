## UX-1 — Source health, legal status and the change queue in v3

Branch `ux-sources`, decisions D-631 to D-640 in `docs/decisions/UX-1.md`. Frontend only, no backend change, no
migration. Branched from `origin/main` at 3bfba4c. End-to-end slot 5.

Files outside `screens/rules/` and `screens/overview/`: the models and `api.service.ts` (`recordRuleStatus`), two new
lazy-only core modules (`rule-sources-api.ts`, `problem-field.ts`, D-633), `core/rules.ts` (`stateOrder`, shared by the
version list and the sources), `core/program-context.ts` (keeps the overview's rule standings), `ui/state-tabs.ts` (a
plain count, D-631), `app.routes.ts` (the Sources route), `theme/icons.spec.ts` (the new chunk's icons), `docs/DESIGN.md`
(a "Sources" screen entry) and `e2e/overview.spec.ts` (a state row may carry a notice link and grows 20 px a notice,
D-640). Nothing in `screens/changes`, `audit`, `report`, `register` or `people`; every audit sentence UX-1 needs already
existed in `audit-sentence.ts`.

The data-mode banner (MODE-1) was checked against DESIGN.md: "Demo data" is plain ink-2 meta text in the top bar with its
notice as the accessible description, no pill and no colour. It passes and is unchanged.

### API gaps (reported, not worked around)
1. `POST /rule-sources` takes no authority class, and governance is ADMIN only, so the Add source dialog has no class
   field; the class is set with Edit governance (D-638).
2. `POST /rule-sources` resolves the host before registering, so the spec's end-to-end source
   `https://example.invalid/rules` is refused. The test asserts that refusal beside the address and runs the remaining
   steps on the seeded Colorado source, which has the same unresolvable host (D-638).

### Spec points
1. **Sources** (D-631, D-632, D-634, D-635): `/rules/sources`, its own lazy chunk (`sources-routes`, 51 kB raw); the
   initial bundle grows by 435 bytes (D-633). One `GET /rule-sources`; rows grouped by state in the state-tab order,
   paused sources last. Columns label, host (Plex Mono, new tab), class word, health mark and word, last check (outcome
   words and relative time, absolute in the title, or "Not checked yet"), next check ("Next in 21 h", "Due now",
   "Paused", "Not scheduled"). Health tones found, missing and quiet only.
2. **Source detail**: a disclosure button with `aria-expanded`; each expansion reads
   `GET /rule-sources/{id}/checks?limit=20` once; governance as a definition list (hosts, paths, identifiers, access and
   its note, owner, interval); the history as a hairline list, newest first: time, outcome words (with the link to the
   draft), HTTP status, hash prefix in Plex Mono with a copy button.
3. **Actions**, hidden for roles without them: Check now (ADMIN, REVIEWER; not for RESTRICTED or BLOCKED; with "Not
   reviewed yet: this check is recorded as unreviewed" for an unreviewed source), one screen-wide 2 s poller up to 60 s
   then "Still checking · Refresh", cancelled on destroy (D-636); Pause and Resume (ADMIN), optimistic, reverted with an
   inline error; Edit governance (ADMIN) and Add source (ADMIN, REVIEWER) as dialogs with inline field errors and focus
   returned (D-637, D-638); the new row fades in over 160 ms, static under reduced motion; an empty state is one line and
   the Add button.
4. **Legal status on the version** (D-639): a definition list under the title, "Not recorded" for unknown values,
   never "in force" for an unknown version; Record status (REVIEWER, ADMIN) appends; "Changes kept behind this draft"
   replaces the "N later changes" sentence.
5. **Overview** (D-640): "No rule in force on <date>: the assessment does not run for this state" (missing), "Upcoming
   from <date>" and "Source stale" (neutral, linked to `/rules/sources?state=XX`) as meta lines in the state's Rules
   cell; the cell names the rule in force today.
6. **Words**: no "compliant" or "meets requirements" in any new template (`ForbiddenWordsTest` scans them).

### Tests
- Unit (`npm test`): `source-view.spec.ts` (health words, tones and shapes; outcome words; relative times; grouping and
  order; tabs; poll stop conditions; role gating; Check now by access), `source-forms.spec.ts` (line parsing; governance
  and new-source validation; server refusals to fields), `rule-status-form.spec.ts` (legal facts, "Not recorded", the
  status dialog's validation), `change-queue.spec.ts` (a component test: two queued observations, given newest first,
  render oldest first under "Changes kept behind this draft" with their hash prefixes and links),
  `overview-view.spec.ts` (notices; the rule in force), `app.routes.spec.ts` (route order), `icons.spec.ts` (the
  Sources chunk).
- End-to-end (`e2e/sources.spec.ts`, consoleGuard on, axe in both themes on every new view): the overview's notices and
  the link to Colorado's sources; a contributor sees no Check now, Pause, Edit governance or Add source; an administrator
  is refused the unresolvable address, edits governance to permitted, checks (the row ends at "Could not fetch"), pauses,
  reloads and reads the history, and the audit trail has the four sentences; a reviewer records a status on a draft and
  the detail and audit trail show it; every action from the keyboard alone, in the exact order host link, Check now,
  Resume or Pause, Edit governance; 400 px and dark without sideways scroll. The keyboard test once failed
  intermittently: the app is zoneless, so an opened row renders on the next frame, and a Tab sent before that frame
  went past the table. The test now waits for the open row's Check now to be visible before tabbing, as a person would.
- The seeded rule screenshots `docs/screens/ui3-3-rules-*` were regenerated by `rules.spec.ts` and are kept on
  purpose: the Rules header now has the Versions and Sources row, and the version shows its legal position.

### Results
`make backend-test` exit 0 (1608 tests); `make frontend-test` exit 0 (448 tests); `LEXVAY_E2E_SLOT=5 make e2e` exit 0
(62 passed, 8 skipped), all on ceb8e33 plus this branch. An earlier e2e run, made while the backend tests loaded the
machine, failed once in `setup.spec.ts` (a fact POST slower than 15 s); the rerun passed.

### Screenshots
`docs/progress/ux-1/`, each at 1440 and 400 px in light and dark (`<name>-<width>-<theme>.png`):
[overview notices](ux-1/overview-notices-1440-light.png), [sources](ux-1/sources-1440-light.png),
[empty state](ux-1/sources-empty-state-1440-light.png), [add source](ux-1/sources-add-1440-light.png),
[governance](ux-1/sources-governance-1440-light.png), [open row after a check](ux-1/sources-detail-1440-light.png),
[record status](ux-1/record-status-1440-light.png), [version legal status](ux-1/version-legal-1440-light.png).
The "Invalid PrimeUI License" notice in the corner is PrimeNG's own without a build-time key (D-080); origin/main's own
screenshots show it too, and UX-1 adds no PrimeUI or Pro import. The orchestrator handles it separately. The change queue has no screenshot: the seeded stack cannot produce a queued observation offline.
