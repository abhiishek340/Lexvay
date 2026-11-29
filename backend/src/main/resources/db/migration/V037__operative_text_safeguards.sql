-- Legal-date and operative-text safeguards (LAW-1 and LAW-2, docs/decisions/LAW-1-2.md). Three changes:
--   1. source_observation_hint can keep the day an agency says a proposed rule may take effect, as ANTICIPATED_EFFECTIVE,
--      which is never an effective date (D-800).
--   2. rule_source gains the two things its text must show before it can count as unchanged: a marker that occurs only in
--      operative text, and a minimum length of operative text (D-802).
--   3. rule_source gets the authority class FEDERAL, for the Code of Federal Regulations (D-804).

ALTER TABLE source_observation_hint DROP CONSTRAINT source_observation_hint_kind_check;
ALTER TABLE source_observation_hint ADD CONSTRAINT source_observation_hint_kind_check
  CHECK (kind IN ('EFFECTIVE', 'ANTICIPATED_EFFECTIVE', 'PUBLISHED', 'ADOPTED', 'REPEALED'));

-- Product rule 5: a source keeps its history and only changes how it is monitored and governed. The trigger is recreated
-- with the new columns (the pattern of V016, V027 and V030).
DROP TRIGGER rule_source_monitoring_only ON rule_source;

ALTER TABLE rule_source DROP CONSTRAINT rule_source_authority_class;
ALTER TABLE rule_source
  ADD CONSTRAINT rule_source_authority_class CHECK (authority_class IN
    ('STATUTE', 'ADMIN_RULE', 'REGISTER', 'BOARD_GUIDANCE', 'BOARD_FORM', 'FEDERAL', 'OTHER')),
  ADD COLUMN operative_marker text
    CONSTRAINT rule_source_operative_marker CHECK (operative_marker IS NULL OR (length(btrim(operative_marker)) > 0 AND length(operative_marker) <= 200)),
  ADD COLUMN min_operative_chars integer
    CONSTRAINT rule_source_min_operative_chars CHECK (min_operative_chars IS NULL OR (min_operative_chars > 0 AND min_operative_chars <= 10000000));

CREATE TRIGGER rule_source_monitoring_only BEFORE UPDATE ON rule_source
  FOR EACH ROW EXECUTE FUNCTION restrict_update_to_columns('active', 'last_checked_at', 'last_content_hash',
                                                           'next_check_at', 'consecutive_failures', 'last_etag', 'last_modified',
                                                           'authority_class', 'allowed_hosts', 'allowed_path_prefixes',
                                                           'expected_identifiers', 'access_status', 'access_note', 'owner_user_id',
                                                           'baseline_profile', 'operative_marker', 'min_operative_chars');
