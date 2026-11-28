-- Source profiles and the dates a source's text states (RG-3, docs/decisions/RG-3.md). Three changes:
--   1. rule_source remembers which profile made its baseline hash, so that a source monitored before profiles existed
--      is re-baselined once, without a draft, when its profile first reads it (D-577).
--   2. source_observation_hint keeps the dates a changed page states, each with the words it was read from. A hint is a
--      proposal for a person to accept through POST /rule-versions/{id}/status; it is never a legal date (D-578).
--   3. rule_source_check can be found by the rule version it created or waits behind, which the view of a rule version reads.

-- Every existing baseline was the hash of the whole page text, which is what the generic profile still hashes.
ALTER TABLE rule_source
  ADD COLUMN baseline_profile text NOT NULL DEFAULT 'GENERIC'
    CONSTRAINT rule_source_baseline_profile CHECK (length(btrim(baseline_profile)) > 0 AND length(baseline_profile) <= 100);

-- Product rule 5: a source keeps its history and only changes how it is monitored and governed. The trigger is
-- recreated with the new column (the pattern of V016 and V027).
DROP TRIGGER rule_source_monitoring_only ON rule_source;
CREATE TRIGGER rule_source_monitoring_only BEFORE UPDATE ON rule_source
  FOR EACH ROW EXECUTE FUNCTION restrict_update_to_columns('active', 'last_checked_at', 'last_content_hash',
                                                           'next_check_at', 'consecutive_failures', 'last_etag', 'last_modified',
                                                           'authority_class', 'allowed_hosts', 'allowed_path_prefixes',
                                                           'expected_identifiers', 'access_status', 'access_note', 'owner_user_id',
                                                           'baseline_profile');

-- The dates a page states, one row per date, appended with the check that observed the page. The offsets locate the
-- quote in the stored document (its pages joined by a newline); the code verified the quote against that text before
-- inserting. suggested_status and version_key are those of the whole observation and repeat on each of its hints.
CREATE TABLE source_observation_hint (
  id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id             uuid NOT NULL REFERENCES tenant(id),
  rule_source_check_id  uuid NOT NULL REFERENCES rule_source_check(id),
  kind                  text NOT NULL CHECK (kind IN ('EFFECTIVE', 'PUBLISHED', 'ADOPTED', 'REPEALED')),
  hint_date             date NOT NULL,
  quote                 text NOT NULL CHECK (length(btrim(quote)) > 0 AND length(quote) <= 300),
  start_offset          integer NOT NULL CHECK (start_offset >= 0),
  end_offset            integer NOT NULL,
  suggested_status      text CHECK (suggested_status IS NULL OR suggested_status IN
                          ('PROPOSED', 'FINAL_NOT_EFFECTIVE', 'IN_FORCE', 'SUPERSEDED', 'REPEALED', 'WITHDRAWN', 'UNKNOWN')),
  version_key           text CHECK (version_key IS NULL OR (length(btrim(version_key)) > 0 AND length(version_key) <= 200)),
  CONSTRAINT source_observation_hint_offsets CHECK (end_offset > start_offset)
);
CREATE INDEX source_observation_hint_check_idx ON source_observation_hint (rule_source_check_id);

-- Same row-level security as every tenant table (V002).
ALTER TABLE source_observation_hint ENABLE ROW LEVEL SECURITY;
ALTER TABLE source_observation_hint FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON source_observation_hint
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());
CREATE INDEX source_observation_hint_tenant_idx ON source_observation_hint (tenant_id);
CREATE TRIGGER source_observation_hint_immutable BEFORE UPDATE OR DELETE ON source_observation_hint
  FOR EACH ROW EXECUTE FUNCTION forbid_change();

-- A rule version reads the observations that made it or wait behind it: only checks that carry a version are indexed.
CREATE INDEX rule_source_check_rule_version_idx ON rule_source_check (rule_version_id) WHERE rule_version_id IS NOT NULL;
