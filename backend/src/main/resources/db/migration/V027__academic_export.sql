-- Governed academic export ingestion (AC-2). An institution delivers an export it already produces to a drop folder or a
-- read-only SFTP account; a scheduled job reads its manifest, verifies every document and maps the institution's own ids
-- to Lexvay records through the services a person's actions use. The manifest holds no student data (product rule 8).
-- Migration numbers follow merge order; this branch renumbers at merge when a lower number is still unmerged.

-- One row per configured export. Connection details and the checkpoint live here; the private key never does: an SFTP
-- source names an environment variable whose value is the path of the key file (D-598).
CREATE TABLE academic_source (
  id                       uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id                uuid NOT NULL REFERENCES tenant(id),
  label                    text NOT NULL CHECK (length(btrim(label)) > 0 AND length(label) <= 150),
  kind                     text NOT NULL CHECK (kind IN ('DROP_FOLDER', 'SFTP')),
  -- The institution's own ids of the programs this source may bring in; NULL means every program in the export.
  program_scope            text[] CHECK (cardinality(program_scope) BETWEEN 1 AND 100),
  schedule_minutes         integer NOT NULL CHECK (schedule_minutes BETWEEN 15 AND 10080),
  active                   boolean NOT NULL DEFAULT true,
  drop_path                text CHECK (length(drop_path) <= 300),
  sftp_host                text CHECK (sftp_host ~ '^[A-Za-z0-9.:-]{1,253}$'),
  sftp_port                integer CHECK (sftp_port BETWEEN 1 AND 65535),
  sftp_user                text CHECK (sftp_user ~ '^[A-Za-z0-9._-]{1,64}$'),
  sftp_directory           text CHECK (sftp_directory ~ '^/' AND length(sftp_directory) <= 500),
  -- No trust on first use: the fingerprint of the server's host key is part of the configuration.
  host_key_fingerprint     text CHECK (host_key_fingerprint ~ '^SHA256:[A-Za-z0-9+/]{43}$'),
  private_key_env          text CHECK (private_key_env ~ '^LEXVAY_ACADEMIC_KEY_[A-Z0-9_]{1,60}$'),
  last_attempt_at          timestamptz,
  last_success_at          timestamptz,
  last_error               text CHECK (length(last_error) <= 2000),
  consecutive_failures     integer NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
  next_sync_at             timestamptz NOT NULL DEFAULT now(),
  -- The last export applied completely. It moves only in the transaction of the last write of a sync.
  checkpoint_export_id     text CHECK (length(checkpoint_export_id) <= 200),
  checkpoint_generated_at  timestamptz,
  created_at               timestamptz NOT NULL DEFAULT now(),
  created_by               uuid REFERENCES app_user(id),
  CONSTRAINT academic_source_connection_matches_kind CHECK (
    (kind = 'DROP_FOLDER' AND drop_path IS NOT NULL AND sftp_host IS NULL AND sftp_port IS NULL AND sftp_user IS NULL
       AND sftp_directory IS NULL AND host_key_fingerprint IS NULL AND private_key_env IS NULL)
    OR (kind = 'SFTP' AND drop_path IS NULL AND sftp_host IS NOT NULL AND sftp_port IS NOT NULL AND sftp_user IS NOT NULL
       AND sftp_directory IS NOT NULL AND host_key_fingerprint IS NOT NULL AND private_key_env IS NOT NULL)),
  CONSTRAINT academic_source_checkpoint_is_whole CHECK ((checkpoint_export_id IS NULL) = (checkpoint_generated_at IS NULL))
);

-- The scheduler's due query: active sources whose time has come. Partial, because inactive sources are never due.
CREATE INDEX academic_source_due_idx ON academic_source (next_sync_at) WHERE active;

-- Which Lexvay record an id of the institution stands for. A row is never changed: an id whose record was replaced (a
-- pathway group is retired and added again, D-586) or that has a new version (a document) gets another row, and the
-- newest row (the highest seq) is the one in force. One external id names one thing in a source (D-600).
CREATE TABLE external_ref (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  seq               bigint GENERATED ALWAYS AS IDENTITY,
  tenant_id         uuid NOT NULL REFERENCES tenant(id),
  source_id         uuid NOT NULL REFERENCES academic_source(id),
  kind              text NOT NULL CHECK (kind IN ('PROGRAM', 'COURSE', 'PATHWAY_GROUP', 'DOCUMENT')),
  external_id       text NOT NULL CHECK (length(btrim(external_id)) > 0 AND length(external_id) <= 200),
  -- The version the institution gave a document; null for every other kind.
  external_version  integer CHECK (external_version >= 1),
  entity_id         uuid NOT NULL,
  created_at        timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT external_ref_version_only_for_documents CHECK ((kind = 'DOCUMENT') = (external_version IS NOT NULL))
);
-- The sync reads every ref of its source in one statement; this index is also what makes a repeated id a conflict.
CREATE UNIQUE INDEX external_ref_key_idx ON external_ref (source_id, kind, external_id, entity_id);

-- A withdrawal by the institution. Nothing it names is deleted (documents and versions are immutable, product rule 5);
-- the row is the record that it was withdrawn, and when.
CREATE TABLE academic_tombstone (
  id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id    uuid NOT NULL REFERENCES tenant(id),
  source_id    uuid NOT NULL REFERENCES academic_source(id),
  kind         text NOT NULL CHECK (kind IN ('PROGRAM', 'COURSE', 'PATHWAY_GROUP', 'DOCUMENT')),
  external_id  text NOT NULL CHECK (length(btrim(external_id)) > 0 AND length(external_id) <= 200),
  entity_id    uuid NOT NULL,
  export_id    text NOT NULL CHECK (length(export_id) <= 200),
  created_at   timestamptz NOT NULL DEFAULT now(),
  UNIQUE (source_id, kind, external_id)
);

-- The report of each sync that applied an export or failed. A sync that finds nothing new records nothing (D-603).
CREATE TABLE academic_sync (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id     uuid NOT NULL REFERENCES tenant(id),
  source_id     uuid NOT NULL REFERENCES academic_source(id),
  job_id        uuid NOT NULL,
  status        text NOT NULL CHECK (status IN ('COMPLETED', 'FAILED')),
  export_id     text CHECK (length(export_id) <= 200),
  mode          text CHECK (mode IN ('FULL', 'DELTA')),
  generated_at  timestamptz,
  started_at    timestamptz NOT NULL,
  finished_at   timestamptz NOT NULL DEFAULT now(),
  error         text CHECK (length(error) <= 2000),
  -- Counts, the ids missing from a full export, the withdrawals and the warnings. Never document text.
  report        jsonb NOT NULL DEFAULT '{}'::jsonb,
  CONSTRAINT academic_sync_error_iff_failed CHECK ((status = 'FAILED') = (error IS NOT NULL))
);
CREATE INDEX academic_sync_latest_idx ON academic_sync (source_id, finished_at DESC);

-- Product rule 7, as for every tenant table (V002).
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['academic_source', 'external_ref', 'academic_tombstone', 'academic_sync']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
    EXECUTE format('CREATE INDEX %I ON %I (tenant_id)', t || '_tenant_idx', t);
  END LOOP;
END $$;

-- The scheduler looks for due sources across tenants under the transaction-local worker flag (D-013). The flag opens
-- one more door here, reading academic_source; queueing the job uses the policy V011 added to job.
CREATE POLICY worker_due_select ON academic_source FOR SELECT
  USING (current_setting('lexvay.worker', true) = 'on');

-- Product rule 5: a source keeps its history and only changes how it is scheduled, its health and its checkpoint; the
-- other tables are append-only.
CREATE TRIGGER academic_source_no_delete BEFORE DELETE ON academic_source FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER academic_source_operation_only BEFORE UPDATE ON academic_source
  FOR EACH ROW EXECUTE FUNCTION restrict_update_to_columns('active', 'schedule_minutes', 'last_attempt_at', 'last_success_at',
    'last_error', 'consecutive_failures', 'next_sync_at', 'checkpoint_export_id', 'checkpoint_generated_at');
CREATE TRIGGER external_ref_immutable BEFORE UPDATE OR DELETE ON external_ref FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER academic_tombstone_immutable BEFORE UPDATE OR DELETE ON academic_tombstone FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER academic_sync_immutable BEFORE UPDATE OR DELETE ON academic_sync FOR EACH ROW EXECUTE FUNCTION forbid_change();
