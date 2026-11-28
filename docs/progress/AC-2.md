## AC-2 — Governed academic export ingestion

Branch `ac-academic-export`, migration V027 (renumbered at merge when a lower number is still unmerged), decisions D-596 to
D-605 in `docs/decisions/AC-2.md`. Folded into `PROGRESS.md` by the orchestrator when the item merges.

## Built

- **V027**: `academic_source` (kind, scope, schedule, health, checkpoint; connection fixed by a column trigger), `external_ref`,
  `academic_tombstone`, `academic_sync`; forced row-level security, the worker-flag read policy for the scheduler, append-only
  triggers, `academic_source_due_idx` and `academic_sync_latest_idx`.
- **Manifest v1** (`schemas/academic-export-v1.json`, strict): the student-data key scan (rule 8) runs before the schema; ids are
  unique; a manifest names its source and may not be older than the checkpoint.
- **`SYNC_ACADEMIC_SOURCE`** (`SyncAcademicSourceHandler`): reads `manifest.json`, applies it through `ProgramService`,
  `CourseService`, `PathwayService` and `DocumentService` (appliers per kind), stores the report and moves the checkpoint in the job's
  transaction; `onFailed` records the failure, the health and `ACADEMIC_SYNC_FAILED` in its own.
- **Connectors**: `DropFolderConnector` (under `LEXVAY_ACADEMIC_DROP_ROOT`, no link followed) and `SftpConnector` (Apache MINA SSHD
  2.20.1, read only, pinned host key checked before authentication, key from a file named by `LEXVAY_ACADEMIC_KEY_<NAME>`).
- **API**: `GET/POST /academic-sources`, `PUT /academic-sources/{id}`, `POST /academic-sources/{id}/sync`,
  `GET /academic-sources/{id}/syncs`; `AcademicSourceScheduler` (off unless `LEXVAY_ACADEMIC_ENABLED`).
- **Changed services**: they accept the system as the actor (`ProgramService`, `CourseService`, `PathwayService`, `ChangeService`,
  `DocumentService`); `CourseService.create` takes the catalog year and a `GroupPlacement`; `DocumentService.store` is what
  `upload` did after reading the file; `PathwayService.add` and `activeGroup`; `FileType.detectExported`.
- **Frontend**: audit sentences and names for the five new actions and the new job type.
- **Docs**: "Academic exports" in OPERATIONS with a fictional sample (`docs/samples/academic-export/`), `.env.example`.

## Tests added or changed

`ManifestParserTest` (39 cases), `DropFolderConnectorTest`, `AcademicSyncTest` (29: FULL then DELTA, replay, changed document,
SHA mismatch, traversal, symbolic link, student-data key, unknown field, tombstones and `NOT_IN_LAST_FULL`, failure midway then retry,
scope, groups, the sample), `SftpSyncTest` (loopback SSHD: wrong host key refused before any login, revoked key, vanished server, link),
`AcademicSourceApiTest`, `AcademicSourceEnqueueTest`, `AcademicSourceSchedulerLoopTest`, `Rule5_AcademicImmutabilityTest`,
`Rule7_AcademicIsolationTest`, `Rule9_AuditCoverageTest` and `InputValidationTableTest` rows, `IndexUsageTest` (due query, newest
syncs), `EndpointLatencyTest` (two read endpoints), frontend `audit-sentence.spec.ts`.

## Reported to the orchestrator

- A program from an export has no jurisdiction and nothing adds one afterwards, so it cannot be assessed (D-599).
- The SFTP host is not subject to `SsrfGuard` (D-598); OPERATIONS says to restrict egress.
- A tombstone is recorded and reported, and nothing in assessment or the pathway reads it yet (D-604).
