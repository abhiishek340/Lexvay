# LAW-1 and LAW-2 progress, with RG-3c

Branch `law-dates-operative`, on top of RG-3b (#84). Decisions D-800 to D-807 in `docs/decisions/LAW-1-2.md`. Evidence class:
fixtures and local runs, with the six new Code-section pages read live on 2026-11-28 under D-720. No cost: no paid service, no model
call, no cloud resource. One migration, `V037` (the next free number on main at the time; V036 is AC-2d's).

## Done

- **LAW-1 remainder.** `HintKind.ANTICIPATED_EFFECTIVE` with the whole sentence and its note as the quote; stored, shown with its
  label and no `datesBasis`, refused as `effectiveFrom` unless a notice of effective date of the same version states the day. The
  derived `attention` line for a proposal 120 days past publication with no notice. EV-3 scenario "proposed rule counted as in
  force", severe false assurance 0 of 17. `UtahSourceReplayTest` now asserts that the proposal and its change state no
  `EFFECTIVE` hint and the refusal. (Already done by RG-3b: the `ANTICIPATED` lookbehind, `Filing ID`, decimal section numbers,
  the PROPOSED suggestion for the agency form, the June 2025 file's description.)
- **LAW-2.** `operative_marker` and `min_operative_chars` on every source (API, registry file, trigger); a text without either is
  `SUSPECT_CONTENT` after the profile has separated the operative text; set for the five Utah sources from the pages read. Registry:
  Code sections 58-60-102, -106 and -117 (verified live) and 34 CFR Part 668 under the new class `FEDERAL`, recommended
  `RESTRICTED` (the host answers an automated request with an access check). The citation cross-check waits for LAW-5.
- **RG-3c.** `SourceProfile.currentVersion`; a check of a shell queues a job for the file it names, within the source's hosts and
  paths, with no conditions; a new version is a change. The registry points at the stable addresses again. Tests on synthetic
  fixtures of the shell and two versions.

## Tests

`make backend-test` and `make eval-lab` after the last change: see the pull request. No frontend change, so no end-to-end run.

## Open

DOM-1: the instrument list, the 120 days and R15-4-5a, the footing of `versionDefault` as the version in force. A federal jurisdiction
(D-807). Showing `attention`, `label` and the follow in the UI (UX-1). The citation cross-check (LAW-5).
