## AC-2c — frontend follow-up: provenance, server health and the withdrawn mark on paths

Branch `ac-export-provenance-ui`, no migration, no new decisions. The backend part (PR #77, V034, D-679 to D-684) is in
`PROGRESS.md`. Folded into `PROGRESS.md` by the orchestrator when the follow-up merges.

## Built

- **Server health**: `AcademicSourceView.health.status` (`NOT_SYNCED`, `CURRENT`, `STALE`, `FAILING`) is what the Academic sources
  screen says. UX-2's `academicSourceHealth` function and its unit table are deleted; `healthView` maps the server value to
  UX-2's words and marks (D-672: "Not synced yet" and "Stale" keep FIX-11's quiet dashed ring) and the test now runs on the status values.
- **Provenance line**: `origin` on `Program`, `Course` and `ProgramDocument` (`ui/origin.ts`). Setup shows "From <source label>, export <id>"
  under the program's title line, or "From <source label>" when the export is null (a reference from before V034), in the quiet
  `lx-meta` style. A course or document row repeats it only when its origin differs from the program's (a later export added it),
  so the first export's courses do not all say the same thing; a record a person created says nothing.
- **Withdrawn mark on paths**: `PathwayMember.withdrawn`. In Graduation paths a withdrawn course's code is followed by the outline square
  and the word "withdrawn" (`lx-withdrawn` with a `compact` input), with the full sentence ("Withdrawn by export <id> on <date>") as its title.
  The course codes are now one inline span each; `memberCodes` is removed.

## Tests added or changed

`ui/origin.spec.ts` (the line, the null export, when a row repeats it), `academic-view.spec.ts` (status words, tones and marks from the
server value), fixtures of `Program`, `Course`, `ProgramDocument` and `PathwayMember` gain the new fields, `setup-model.spec.ts`
(`memberCodes` removed). End to end, in `e2e/academic.spec.ts`: the program's origin line reads "From <label>, export <first export>", is not
repeated on its courses, and the withdrawn mark sits beside COUN 650 only in the paths table, accessible (axe).

## Screenshots

`docs/screens/ux-2/setup-readiness`, `setup-withdrawn-course` and `setup-withdrawn-program` retaken (the origin line now sits under the
title); `setup-paths-withdrawn` is new. Light and dark at 1440 and 400 px.
