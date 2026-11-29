-- Student-data screening and quarantine (PRIV-1, product rule 8). A document whose text trips a deterministic rule is
-- held: it is not searchable, not sent to a model, not packaged. A person with the ADMIN role then confirms it clean or
-- withdraws it. Nothing is overwritten (rule 5): a document's privacy state is its newest event, and no event means
-- clean. Reasons are rule codes, never the matched text.
--
-- Three append-only tables, each with row-level security (V002) and the immutability trigger (V003):
--   document_privacy_event   what the screen or an administrator did to a document
--   tenant_privacy_setting   the tenant's student-ID masks and staff email domains; the newest row is in force
--   document_attestation     that the uploader attested the file is a curriculum document

CREATE TABLE document_privacy_event (
  id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id    uuid NOT NULL REFERENCES tenant(id),
  seq          bigint GENERATED ALWAYS AS IDENTITY,
  document_id  uuid NOT NULL REFERENCES document(id),
  kind         text NOT NULL CHECK (kind IN ('SCREEN_FLAGGED', 'CONFIRMED_CLEAN', 'WITHDRAWN')),
  reasons      text[] NOT NULL DEFAULT '{}',
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid REFERENCES app_user(id),
  CONSTRAINT flagged_event_names_its_reasons CHECK (kind <> 'SCREEN_FLAGGED' OR cardinality(reasons) > 0)
);

-- The one read: the newest event of a document (the shared predicate of DocumentPrivacy).
CREATE INDEX document_privacy_event_document_idx ON document_privacy_event (document_id, seq DESC);
CREATE INDEX document_privacy_event_tenant_idx ON document_privacy_event (tenant_id);

CREATE TABLE tenant_privacy_setting (
  id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id            uuid NOT NULL REFERENCES tenant(id),
  seq                  bigint GENERATED ALWAYS AS IDENTITY,
  id_masks             text[] NOT NULL DEFAULT '{}',
  staff_email_domains  text[] NOT NULL DEFAULT '{}',
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid NOT NULL REFERENCES app_user(id)
);
CREATE INDEX tenant_privacy_setting_tenant_idx ON tenant_privacy_setting (tenant_id, seq DESC);

CREATE TABLE document_attestation (
  id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id    uuid NOT NULL REFERENCES tenant(id),
  document_id  uuid NOT NULL UNIQUE REFERENCES document(id),
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid NOT NULL REFERENCES app_user(id)
);
CREATE INDEX document_attestation_tenant_idx ON document_attestation (tenant_id);

ALTER TABLE document_privacy_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE document_privacy_event FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON document_privacy_event
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());

ALTER TABLE tenant_privacy_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_privacy_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tenant_privacy_setting
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());

ALTER TABLE document_attestation ENABLE ROW LEVEL SECURITY;
ALTER TABLE document_attestation FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON document_attestation
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());

CREATE TRIGGER document_privacy_event_immutable BEFORE UPDATE OR DELETE ON document_privacy_event
  FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER tenant_privacy_setting_immutable BEFORE UPDATE OR DELETE ON tenant_privacy_setting
  FOR EACH ROW EXECUTE FUNCTION forbid_change();
CREATE TRIGGER document_attestation_immutable BEFORE UPDATE OR DELETE ON document_attestation
  FOR EACH ROW EXECUTE FUNCTION forbid_change();
