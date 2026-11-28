### UX-2 — Academic sources and exported programs in v3 (D-671 to D-678)

Work item UX-2 in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-671 — Provenance is deferred to AC-2c.** The spec's first bullet of item 2, "From <source label>, export <id>" on a program,
course or document an export created, has nothing to stand on: the program, course and document views carry `withdrawn` and
nothing about where the record came from, `external_ref` (V029) holds the source but no export or sync id, and a sync report lists
counts and the withdrawn and missing external ids, never the records it created. UX-2 made no backend change, as its spec requires,
and the orchestrator moved the line to a new backend item, AC-2c: an export or sync id on `external_ref`, an `origin` on the
views, and the UI line with its tests. Nothing in UX-2 guesses provenance from audit entries or timestamps.

**D-672 — An academic source's health is derived in the browser, in one function, until AC-2c moves it.** AC-2 exposes the
facts (`lastAttemptAt`, `lastSuccessAt`, `lastError`, `consecutiveFailures`) and no health. `academicSourceHealth` in
`screens/academic-sources/academic-view.ts` is the only place it is computed, named for the backend's `AcademicSourceHealth.of`:
1. any failure since the last success (`consecutiveFailures > 0`) is **FAILING**, "Failing, N in a row" (`missing`). One is
   enough: AC-2 records a failure only once the sync job has given up, so it is never a passing glitch;
2. no successful sync is **NOT_SYNCED**, "Not synced yet", FIX-11's rule: a source is never current for having existed;
3. a last success older than twice the schedule is **STALE**, "Stale";
4. otherwise **CURRENT**, "Current" (`found`).
Pausing does not enter the rule, though the item's direction listed `active` among its inputs: a paused source's last export
ages like any other's, and saying "Current" for a source nobody has read in a month because it was paused would describe the
setting rather than the data. The schedule column says "Paused" beside it. One meaning has one mark on both sources screens:
"Not synced yet" is drawn exactly as FIX-11's "Not read yet" (the dashed ring, `ink-3` mark beside an `ink-2` word), and
"Stale" as the rule sources' stale; the word tells the two apart. `academic-view.spec.ts` compares the marks and tones with
the rule Sources view's `healthView`, and DESIGN.md's mark table has one row for "never read". Health is about exports
arriving, never about the programs or the law.

**D-673 — What the two sources screens share lives in ui/, the rest stays with each screen.** UX-1's relative time
(`ui/relative-time.ts`), its request poller (`ui/pending.ts`, now generic over the marker that moves when the result is in: a
check's time for rule sources, the last attempt for academic sources) and the styles of a table whose rows open in place
(`ui/disclosure.css`: the disclosure button and caret, the detail row, the definition list, the history heading and list, the
technical `<details>`) are shared. The dialog form styles moved from `screens/rules/form-dialog.css` to `ui/form-dialog.css`
for the same reason; four rules dialogs point at the new path. The column layouts, the history rows and the 720 px block layout
stay with each screen, because their columns differ. UX-1's governance list now uses the shared `lx-detail-list` class; its look
is unchanged.

**D-674 — Academic sources is a Workspace entry for every role.** `GET /academic-sources` answers every signed-in role and
holds nothing secret, so contributors, reviewers and signers see whether the nightly drop arrived; every control that changes a
source is an administrator's and is hidden, not disabled, for anyone else (`academicActions`). It sits after People with priority
15, so at 400 px it waits behind More with the report and the audit trail. Its rail icon is Phosphor `ArrowLineDown`, chosen over
`DownloadSimple` and `GraduationCap` because it is the smallest of the three that reads as "comes in": the initial bundle grows
by 467 bytes (117 gzipped), within the item's 0.5 kB.

**D-675 — A sync reads as one line of what it did.** Each row of the history shows when the sync finished, the export id in
Plex Mono over its mode ("Full", "Delta") and, for the sync whose export is the source's checkpoint, "Checkpoint"; then
`syncCountsText`: "1 program, 3 courses, 2 groups and 1 document created · 0 unchanged · 0 withdrawn". Created, unchanged and
withdrawn are always shown, zeros included, because they are the numbers an administrator checks; replaced groups and records a
full export no longer lists are added only when there are any. A document whose bytes Lexvay already held counts as unchanged.
A failed sync shows the missing mark with "Failed" and its reason behind "Why it failed"; an applied sync's warnings wait behind
"N warnings". The history is read when a row opens, and again when a sync the person asked for finishes while it is open.

**D-676 — Add source asks for where the export is, never for a secret.** The kind is a segmented control (Drop folder, SFTP).
A drop folder takes a folder under the server's drop root; SFTP takes host, port (22 by default), user, directory, the pinned
host key fingerprint in Plex Mono with "Compare with `ssh-keygen -l`", and the **key reference**, the server's
`LEXVAY_ACADEMIC_KEY_...` variable that holds the key file's path, which is what AC-2 stores. No field takes a key, and the
request has none. The dialog checks every field by `CreateAcademicSourceRequest`'s patterns and `ExportPaths`, because bean
validation answers with a generic sentence; an MD5 fingerprint is named as such. A path refusal from the server is shown beside
its field, anything else above the form. The program scope is not asked: the spec does not list it, every program of the export
is then accepted, and the detail says so. Every dialog (`theme/dialog-tokens.ts`) now puts its footer under a hairline with
16 px above the buttons: on a 400 px window a tall form scrolls inside its body, which ends at the line, so the buttons never
seem to lie over the last field. `academic.spec.ts` measures it at 400 px for every form dialog: both Add source dialogs, Edit
governance, New rule version, Record status, Add course and New catalog year.

**D-677 — A withdrawal is shown where the record is, neutral, and counted out.** `ui/withdrawn.ts` draws the outline square in
`ink-2` and "Withdrawn by export <id> on <date>", the date in UTC as the server's refusal names it. Courses and documents keep their
rows in setup with the line under their name; the setup step counts, `firstOpenStep` and the readiness checks leave withdrawn
records out, as the assessment does (AC-2b). A withdrawn program shows the line and its reason at the top of setup and the
overview. Run assessment is not offered on either; the overview's primary action is then empty, and Readiness says "Run assessment
is not offered: an export withdrew this program." Signing an earlier assessment stays possible, as the API allows. "New catalog
year" stays on a withdrawn course, because the API takes it and nothing is hidden. Two older faults of setup are fixed with it:
the Courses table's "Required" and "Elective" were bordered Labels and are now plain words in `ink-2` (DESIGN.md's Label
examples no longer name them), and `licenseLabel` no longer appends "license" to a type that already ends in the word, as an
exported program's "Fictional counselor license" does ("license license" before).

**D-678 — Target states are listed and added in Readiness.** Readiness lists the program's target states above the checklist,
and an administrator adds one with a Select of the states that are not targets yet and "Add state". The help line under it says
a state cannot be removed and why: membership is not versioned, so removing one would rewrite what earlier assessments covered.
A program without target states, as an export brings one in, fails the first check with "No target states yet" and blocks the
run. The States step's note changes from "Fixed once created" to "More are added in Readiness", and the Help's "Fixed once created"
no longer names states. The endpoint is called through `core/program-states-api.ts`, a lazy module like `RuleSourcesApi`, and
the program is read again through `ProgramContext.refreshAfterChange`. The end-to-end stack sets `LEXVAY_ACADEMIC_DROP_ROOT` to a
folder under its temporary file store (`scripts/e2e.sh`), the test writes the sample export there with Node `fs`, and the spec runs
last (`academic` project), because the export adds a program to the tenant.
