## AC-2c — Export provenance and academic source health in the API

Branch `ac-export-provenance`, migration V034, decisions D-679 to D-684 in `docs/decisions/AC-2c.md`. Folded into `PROGRESS.md`
by the orchestrator when the item merges.

## Built

- **V034**: `external_ref.academic_sync_id` (nullable, deferred foreign key) and `external_ref_entity_idx (tenant_id, kind, entity_id, seq)`.
- **Provenance**: every reference an export writes names its sync; `origin: { sourceId, sourceLabel, exportId | null } | null` on the
  program list and view, the course list, the program document list and the document view, read in the view's own statement.
- **Pathway member**: `withdrawn: { exportId, at } | null` on `PathwayView.Member`, from the statement that already read the tombstone.
- **Health**: `AcademicSourceHealth` (`CURRENT`, `NOT_SYNCED`, `STALE`, `FAILING`) computed when a source is read and returned as `health.status`.
- **Not in this PR**: the frontend part (items 3 and 4 on the screens), which waits for UX-2 to merge.

## Tests added or changed

`AcademicSourceHealthTest`, `ExportProvenanceTest`, `IndexUsageTest` and `PerfSeed` (origins), `Rule5_AcademicImmutabilityTest`, `Rule7_AcademicIsolationTest` and `DropFolderConnectorTest` (new signatures).
