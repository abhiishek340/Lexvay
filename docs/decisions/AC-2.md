### AC-2 — Governed academic export ingestion (D-596 to D-605)

Work item AC-2 in `docs/ROADMAP.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-002 addendum (AC-2).** `org.apache.sshd:sshd-sftp` 2.20.1 (Apache MINA SSHD, released 2026-10-15, the newest release that
is not a milestone on Maven Central on 2026-11-28; `3.0.0-M7` is a milestone and was not used). It brings `sshd-core` and
`sshd-common` 2.20.1 transitively, and `sshd-core` also holds the server the tests start in-process on the loopback interface
(`SshServer` with `SftpSubsystemFactory`), so there is no separate test dependency. Ed25519 and RSA keys written by
`ssh-keygen` (OpenSSH format) load with the Bouncy Castle 1.87 already on the class path, and their fingerprints equal what
`ssh-keygen -l` prints (checked by loading both kinds). Nothing else was added.

**D-596 — An export is pulled by a job per source, and a person only authorizes it once.** `academic_source` is a tenant row
(V029) with a kind (`DROP_FOLDER` or `SFTP`), a label, a schedule in minutes (15 to 10080), an optional scope, health and a
checkpoint. `AcademicSourceScheduler` queues `SYNC_ACADEMIC_SOURCE` for every active source whose `next_sync_at` has come, as
the rule source scheduler does: one statement across tenants under the worker flag (the policy is `worker_due_select`, and
queueing uses the policy V011 gave `job`), never a second job while one is queued or running, and the partial index
`academic_source_due_idx`. It is off unless `LEXVAY_ACADEMIC_ENABLED` is true, so a laptop, the demo and the tests read no
folder and open no connection by themselves. An administrator can also ask for a sync now (`POST /academic-sources/{id}/sync`,
202 with the job, 409 while one waits). Only an administrator creates, changes or runs a source; every signed-in role may read the
list and the reports, which hold no secret. Rejected: an upload endpoint for exports (the point is that nobody uploads again),
and a source per tenant in configuration (a pilot adds and pauses sources without a deployment).

**D-597 — The manifest is a contract the schema holds, and rule 8 is checked before it.** Version 1 is
`schemas/academic-export-v1.json` (JSON Schema 2020-12, `additionalProperties: false` everywhere, loaded by the existing
`JsonSchemaValidator`). The parser decodes strict UTF-8, parses, and walks every key at any depth: a key that matches
`student|grade|roster|enrol|ssn|dob|transcript` (any case, anywhere inside the key) refuses the whole manifest with a reason
that names the key's path and never its value, and only then applies the schema. Beyond the schema it requires that one id names
one item of the manifest and that an id is not both listed and withdrawn. Two checks tie a manifest to its source: its
`sourceId` must be the id of the source it was read for (so an export dropped into another source's folder, or the wrong
tenant's, is refused, and the institution is told the id when the source is added), and its `generatedAt` must not be earlier
than the checkpoint's (an old export put back cannot undo a newer one). Everything an export creates goes through the services
a person's action uses (`ProgramService`, `CourseService`, `PathwayService`, `DocumentService`), so rules, audit, versioning,
the change events of a new course version and the pathway placement of AC-1 apply. `DocumentService.store` is what
`upload` already did after reading the file, with the same limits, duplicate rule, audit entry and ingest job; `FileType.detectExported`
adds HTML for exports only. Those services took the signed-in user as the actor; they now accept the system (a null actor, as
`ChangeService` already did for rule sources), and the audit entries of a sync say System. A refusal a service makes
(`IllegalArgumentException`, `ConflictException`) refuses the export with the service's own reason, because retrying does not change it.

**D-598 — Where an export is read from is fixed when the source is added, and nothing outside it is reachable.** A drop folder
is a path relative to `LEXVAY_ACADEMIC_DROP_ROOT` (no `..`, no absolute path, no backslash, no control character); with no root
configured a drop folder cannot be added. Every path read, the folder itself and each `relativePath` of the manifest, is
resolved one segment at a time without following links: a symbolic link anywhere on the way, a directory where a file is
expected, a missing file or a file over the upload limit (`spring.servlet.multipart.max-file-size`) refuses the export. An SFTP
source names host, port (22 by default), user, an absolute remote directory, the **pinned host key fingerprint**
(`SHA256:` as `ssh-keygen -l` prints it, required, no trust on first use) and the name of an environment variable
`LEXVAY_ACADEMIC_KEY_<NAME>` whose value is the path of the private key file. The variable name has that prefix so a source
cannot make the server read another variable, and the key never enters the database, the audit trail or an API response. The
client sends only `lstat` and reads; it offers public-key authentication only; connect, login and idle time are bounded by
`LEXVAY_ACADEMIC_SFTP_TIMEOUT` (30 s). The fingerprint is compared during key exchange, before a credential is offered, so a
server that is not the pinned one never sees the account name or the key (`SftpSyncTest` counts the logins the server was asked
to judge: zero). A host key that is not the pinned one and a login the server refuses fail the sync at once; a server that
cannot be reached is retried by the job runner (three attempts) and then fails. The connection of a source is never edited: the
database trigger lets only `active`, `schedule_minutes`, the health fields and the checkpoint change (rule 5), so the history
of what was read from where stays true. A different location is a different source, and the institution puts the new source's id in its
manifest. The SFTP host is not subject to `SsrfGuard`: a campus server is often on a private address, the tenant's administrator
chooses it, and the pinned key limits what answers. An operator who runs the service where it can reach internal addresses
should restrict egress (OPERATIONS, "Academic exports").

**D-599 — A program from an export has no jurisdiction.** The spec lists name, license type and catalog year for a program,
and `ProgramService.create` accepts an empty list of jurisdictions (the rule is in the controller's validation only), so a
program from an export is created with none. Assessment refuses a program without a target jurisdiction, and no endpoint adds
one to an existing program, so a program from an export cannot be assessed yet. This is reported, not fixed here: the choice is
either an optional `jurisdictions` list in the manifest (additive, still strict) or an endpoint that adds a jurisdiction to a
program, and both are the orchestrator's. A program that is already known is never changed by an export; a different name,
license type or catalog year is a warning in the sync report.

**D-600 — `external_ref` says which record an id stands for, and one id names one thing.** A ref is `(source, kind, external
id, entity id)`, plus the document version for documents, in an append-only table (rule 5). The newest row of an id is the one in
force. A pathway group that changed is retired and added again (D-586), and the id then has two rows; a document with a new
version has one row per version. Asking for an id as another kind than the one it was first used for is a refusal, so an id of a
program cannot later mean a course and a withdrawal by id is unambiguous. Every ref and tombstone of the source is read in one
statement when the sync starts and kept in step with what the sync writes, so mapping costs no query. The unique index
(`source_id, kind, external_id, entity_id`) also serves that read.

**D-601 — Courses, versions and groups.** A new course is created with a first version for the catalog year the export states
(`CourseService.create` took the program's year before; the extra argument is new and the old signature delegates). A known
course whose newest version differs in catalog year, required flag, credits (compared as amounts, 3 and 3.00 are equal; unknown
differs from known) or credit unit gets a new version superseding the newest, with its change event; one that does not differ is
untouched. The code and title of a course are not versioned, so a difference is a warning and nothing changes. A course code that
already exists in the program but was not brought in by this source refuses the export. Courses join the "Required courses" or
"Electives" group as people's do (D-588), except for a program and catalog year for which the manifest states groups
(`pathwayGroups`, optional): there the export defines the pathway, and a course that is not in one of its groups is not placed
(`GroupPlacement.NONE`), because a course in both an automatic group and a stated one makes the pathway minimum unknown (D-589).
A stated group names its courses by id and has no citation (rule 2 forbids an evidence span that was not verified against stored
text, and the text of an export's documents does not exist until its ingest job has run). A group that differs from the group in
force (catalog year, label, kind, minimum or members) is retired with the export as the reason and added again; one a person
retired is not brought back, which is a warning; an unchanged group is left alone. A group that asks for more courses than it
has refuses the export, with the pathway service's reason.

**D-602 — A full export deletes nothing.** In `FULL` mode, a record of this source that the manifest no longer lists and the
institution has not withdrawn is listed in the report with the state `NOT_IN_LAST_FULL`, and nothing happens to it. In `DELTA`
mode nothing is reported as missing. Only `deletedIds` withdraw. A source can have a scope (`program_scope`, the institution's
program ids): programs outside it, and the courses, groups and documents that belong to them, are skipped and counted as
`outOfScope`; they are still read and checked against the schema, because a manifest is accepted or refused as a whole.

**D-603 — One transaction, one checkpoint, and a failure leaves everything as it was.** The sync is the job's transaction: the
manifest is read, validated and applied, the sync report is stored and the checkpoint (`exportId` and `generatedAt`) moves in
the same transaction as the last write, together with the source's health. If anything fails, nothing of the export is kept (the
files the file store already holds are unreferenced objects, as after a failed upload), the checkpoint stays, and the next
scheduled sync starts from the same state. `SyncAcademicSourceHandler.onFailed` runs after the last attempt in a transaction of
its own and stores a `FAILED` report, one more consecutive failure and the reason on the source, and audits
`ACADEMIC_SYNC_FAILED`. The reason never holds document text: it names ids, paths and counts. Idempotency does not rest on the
transaction alone: an `exportId` equal to the checkpoint does nothing, a document version already brought in is neither read nor
stored again, and content a program already holds is not stored twice (SHA-256, the duplicate rule of an upload). A sync that
finds the export already applied records no report and no audit entry of its own, only the source's `last_attempt_at` and
`last_success_at`, because a schedule of fifteen minutes would otherwise write ninety-six rows a day that say nothing. The
trade-off is that a long export holds one database transaction while it reads files; the pilot's exports are small, and a
partial application is worse than a slow one.

**D-604 — Documents are brought in by version, and withdrawals are tombstones.** A document names the program or the course it
belongs to; a course's documents attach to that course's newest version. A version is brought in once: the same version again is
not read, the same version with other content is refused ("a revised file needs a new version number"), a version that is not
known and older than the newest known is refused, and a new version is a new document beside the old one. The file is used only
after its SHA-256 equals the manifest's; a PDF, DOCX, TXT or HTML file within the upload limits, whose type is detected from its
name and leading bytes, is the only kind accepted. A withdrawal inserts an `academic_tombstone` (append-only, unique per
source, kind and id) and deletes nothing, because documents and versions are immutable. An id that was withdrawn cannot be listed
again (a record that comes back needs a new id), and an id that was never brought in is a warning. The tombstones are
returned in the sync report; nothing in assessment or the pathway reads them yet, so a withdrawn course still takes part
until a person acts, which is for a later item and the UI.

**D-605 — API, audit and what is left out.** `GET /academic-sources` (with health, checkpoint and next sync),
`POST /academic-sources`, `PUT /academic-sources/{id}` (pause or resume and the schedule only), `POST /academic-sources/{id}/sync`
and `GET /academic-sources/{id}/syncs?limit=` (newest first, at most 200). Audited: `ACADEMIC_SOURCE_CREATED` (label, kind and
the connection without secrets), `ACADEMIC_SOURCE_CHANGED` (new and previous values), `ACADEMIC_SYNC_REQUESTED`,
`ACADEMIC_SYNC_COMPLETED` (export id, mode and counts) and `ACADEMIC_SYNC_FAILED` (the reason). They are listed in
`Rule9_AuditCoverageTest`, `InputValidationTableTest` and `audit-sentence.ts` with its spec; the four tables carry forced
row-level security (`Rule7_AcademicIsolationTest`) and `forbid_change()` or the column trigger (`Rule5_AcademicImmutabilityTest`).
Not done, on purpose: a screen (a later item), conditional GET or change detection by file time (the manifest is small and
the checkpoint decides), resuming a transfer, encrypted private keys, `known_hosts` files, host key rotation (a new fingerprint
is a new source, D-598), and the pathway or assessment treatment of a withdrawn record (D-604).
