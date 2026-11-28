## UX-2 — Academic sources and exported programs in v3

Branch `ux-academic`, no migration, decisions D-671 to D-678 in `docs/decisions/UX-2.md`. Folded into `PROGRESS.md` by the
orchestrator when the item merges. No backend change.

## Built

- **Academic sources** (`/academic-sources`, Workspace, after People, its own lazy chunk; every role reads it). One
  `GET /academic-sources` as a hairline table: label, kind (SFTP host in Plex Mono), schedule or Paused, last attempt and last
  success as relative time with the absolute time in a `title`, health as a mark and a word (D-672). An open row reads
  `GET /academic-sources/{id}/syncs` once and lists the last 20 syncs, newest first: export id, mode, checkpoint, what each created,
  left unchanged and withdrew, a failed sync's reason and an applied sync's warnings behind `<details>` (D-675).
- **Administrator actions**, hidden for every other role: Sync now (one screen-wide poller every 2 s, at most 60 s, then "Still
  syncing" with Refresh), Pause and Resume (optimistic, put back with the server's reason), and Add source, a dialog for a drop
  folder or an SFTP account with the pinned fingerprint and the server-side key reference; no key is entered or sent (D-676).
- **Program setup**: withdrawn courses and documents keep their rows with "Withdrawn by export <id> on <date>" and leave the counts
  and the readiness checks; a withdrawn program says so at the top and Run assessment is not offered, with the reason in words
  (D-677). Readiness lists the target states and lets an administrator add one, add-only, with the reason removal is not
  available; a program without target states is blocked with "No target states yet" (D-678).
- **Overview**: a withdrawn program's notice under the title and no Run assessment.
- **Shared in `ui/`** (D-673): `relative-time.ts`, `pending.ts`, `disclosure.css`, `form-dialog.css` (moved from `screens/rules`),
  `withdrawn.ts`. UX-1's Sources view uses them, unchanged in behaviour and look.
- **Docs**: DESIGN.md's screen list has "Academic sources"; this file and the decisions.

## Bundle

The initial bundle grows by 495 bytes (141 gzipped) against main: the rail entry, its route, the `ArrowLineDown` icon and the
`licenseLabel` fix. The screen is its own
chunk (`academic-sources-routes`, 42.7 kB, 11.0 kB gzipped). The target-state call lives in `core/program-states-api.ts`, loaded
with program setup.

## Tests added or changed

- Unit: `academic-view.spec.ts` (health table, shapes, schedule and next sync words, sync count formatting, role gating, the
  poller's marker, the outcome sentence), `academic-forms.spec.ts` (fingerprint validation, drop folder and SFTP rules, the request
  never carries a key, refusals beside their field), `withdrawn.spec.ts` (the withdrawn line, UTC day), `relative-time.spec.ts`,
  `setup-model.spec.ts` (no target states, withdrawals left out of readiness and the first step, addable states),
  `overview-view.spec.ts` (no run for a withdrawn program), `navigation.spec.ts` and `commands.spec.ts` (the new entry),
  `icons.spec.ts` (the new chunk's icons). Fixtures that build programs, courses and documents name `withdrawn`.
- End to end, `e2e/academic.spec.ts` (its own project, last), axe on every view at zero serious or critical in both themes: an
  administrator adds a drop folder for the fictional sample export and syncs it (created counts); the history; the exported program
  gets a target state and the audit trail records it; a second export withdraws COUN 650 and setup says so on that course; a
  reviewer sees no administrator control; keyboard-only operation; 400 px in the dark theme; a third export withdraws the program
  and setup and the overview say so with no run. `people.spec.ts` and `shell.spec.ts` expect the new entry behind More at 400 px.
- `scripts/e2e.sh` sets `LEXVAY_ACADEMIC_DROP_ROOT` to a folder under the stack's temporary file store.

## Screenshots

`docs/screens/ux-2/`, light and dark at 1440 and 400 px: `empty`, `add-sftp`, `add-drop-folder`, `sources`, `setup-readiness`,
`setup-withdrawn-course`, `overview-withdrawn`, `setup-withdrawn-program`; and every form dialog at 400 px in both themes:
`dialog-add-academic-sftp`, `dialog-add-rule-source`, `dialog-governance`, `dialog-new-rule-version`, `dialog-record-status`,
`dialog-add-course`, `dialog-new-catalog-year`.

## Departures from the spec

- Provenance ("From <source label>, export <id>") is not built: the API does not say where a record came from. Deferred to AC-2c
  by the orchestrator (D-671).
- Health ignores the pause (D-672): a paused source's data ages like any other's.

## Review fixes

- Setup's Courses table says "Required" and "Elective" as plain words in `ink-2`, no longer as bordered Labels (older than UX-2).
- `licenseLabel` no longer says "license license" for a type that already ends in the word (older than UX-2).
- Every dialog's footer sits under a hairline, below a body that scrolls on its own; `academic.spec.ts` measures it at 400 px for
  every form dialog, UX-1's included.
- "Not synced yet" and "Stale" take the rule sources' quiet dashed ring, the same mark and tone as FIX-11's "Not read yet";
  DESIGN.md's mark table has one row for "never read".
