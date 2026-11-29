-- A cited law that stops being in force reopens the signed determinations that cite it (LAW-7).
-- One change event per rule version and cause, of the new kind RULE_STATUS. Its old_id and new_id are both the id of the rule
-- version (as both are the program's for a withdrawal, V036). The event keeps what the register and the Changes screen say
-- without reading anything that could change: the word for the cause (the recorded legal status, or EXPIRED when the end date
-- passed under a final status), the date it applies from, and the status row it rests on. That row is null when the version's
-- own creation values carry the end date, because no correction was ever recorded. The table stays append-only: only its status
-- changes (V003), and the new columns are set when the event is made.

ALTER TABLE change_event DROP CONSTRAINT change_event_kind_check;
ALTER TABLE change_event ADD CONSTRAINT change_event_kind_check
  CHECK (kind IN ('RULE_VERSION', 'COURSE_VERSION', 'PATHWAY', 'WITHDRAWAL', 'RULE_STATUS'));
ALTER TABLE change_event ADD COLUMN rule_status text
  CHECK (rule_status IN ('PROPOSED', 'SUPERSEDED', 'REPEALED', 'WITHDRAWN', 'UNKNOWN', 'EXPIRED'));
ALTER TABLE change_event ADD COLUMN rule_status_on date;
ALTER TABLE change_event ADD COLUMN rule_version_status_id uuid REFERENCES rule_version_status(id);
ALTER TABLE change_event ADD CONSTRAINT change_event_rule_status_matches_kind
  CHECK ((kind = 'RULE_STATUS') = (rule_status IS NOT NULL));
ALTER TABLE change_event ADD CONSTRAINT change_event_rule_status_is_whole
  CHECK ((rule_status IS NULL) = (rule_status_on IS NULL) AND (rule_status IS NOT NULL OR rule_version_status_id IS NULL));

-- The nightly expiry check queues one job per tenant, so something has to read the list of tenants across them. Like the other
-- schedulers' doors since SEC-5 (V039), it is a SECURITY DEFINER function owned by the role nobody can log in as, with its
-- search_path pinned, that answers with a count and reads nothing but the tenants' ids: no policy honours a session setting.
-- The definer role gets the one read policy the function needs; the service's role gets EXECUTE and no access to the table.
GRANT SELECT ON tenant TO lexvay_definer;
CREATE POLICY definer_read ON tenant FOR SELECT TO lexvay_definer USING (true);

-- One CHECK_RULE_EXPIRY job per tenant, working on the tenant itself, unless one is already queued or running.
CREATE FUNCTION worker_enqueue_rule_expiry() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  WITH queued AS (
    INSERT INTO public.job (tenant_id, type, entity_id, payload)
    SELECT t.id, 'CHECK_RULE_EXPIRY', t.id, '{}'::jsonb
    FROM public.tenant t
    WHERE NOT EXISTS (SELECT 1 FROM public.job j WHERE j.type = 'CHECK_RULE_EXPIRY' AND j.status IN ('QUEUED', 'RUNNING')
                      AND j.entity_id = t.id)
    RETURNING id)
  SELECT count(*)::integer FROM queued
$$;

GRANT CREATE ON SCHEMA public TO lexvay_definer;
ALTER FUNCTION worker_enqueue_rule_expiry() OWNER TO lexvay_definer;
REVOKE CREATE ON SCHEMA public FROM lexvay_definer;
REVOKE EXECUTE ON FUNCTION worker_enqueue_rule_expiry() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION worker_enqueue_rule_expiry() TO ${app_role};
