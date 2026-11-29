-- Database privilege separation (SEC-5, D-792 to D-799). Two things the service's own database role could do until now:
--   1. UPDATE and DELETE rows of the append-only tables (the immutability triggers refuse them, but the trigger is the only
--      thing in the way, and a role that owns nothing should not hold the privilege at all);
--   2. open the cross-tenant doors itself, because the policies named for sign-in lookup, the job worker and the spend gate
--      honoured a session setting that any statement of the service's role can set (set_config('lexvay.worker', 'on')).
-- The doors become SECURITY DEFINER functions that return only what their caller needs, owned by a role nobody can log in
-- as; the policies that honoured the settings are dropped.
--
-- ${app_role} is the service's database role (LEXVAY_DB_APP_USER), passed to Flyway as a placeholder. The role
-- lexvay_definer is created, with the other two, by db/initdb/01-roles.sh: the owner role cannot create roles.

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'lexvay_definer') THEN
    RAISE EXCEPTION 'The NOLOGIN role lexvay_definer does not exist; create it with db/initdb/01-roles.sh (docs/OPERATIONS.md, "Database roles")';
  END IF;
  IF NOT pg_has_role(current_user, 'lexvay_definer', 'MEMBER') THEN
    RAISE EXCEPTION 'The migration role % is not a member of lexvay_definer; db/initdb/01-roles.sh grants it', current_user;
  END IF;
END $$;

-- 1. Append-only tables ------------------------------------------------------------------------------------------------
-- The list is read from the catalogue, never written by hand: a table is append-only for a command when a row trigger
-- of forbid_change() fires on it, and limited to some columns when restrict_update_to_columns() does. The service's role
-- loses UPDATE (and keeps it only on the columns the trigger allows), DELETE, and TRUNCATE (never granted, revoked so that
-- it stays so). Every migration that adds an immutable table calls this function again; the Rule 5 privilege test fails
-- when one forgets.
CREATE FUNCTION seal_append_only_tables(p_app_role name) RETURNS void
LANGUAGE plpgsql
AS $$
DECLARE
  r record;
BEGIN
  FOR r IN
    SELECT tg.tgrelid::regclass AS tbl,
           coalesce(bool_or(p.proname = 'forbid_change' AND tg.tgtype & 16 <> 0), false) AS update_forbidden,
           coalesce(bool_or(p.proname = 'forbid_change' AND tg.tgtype & 8 <> 0), false) AS delete_forbidden,
           coalesce(array_agg(DISTINCT a.col) FILTER (WHERE a.col IS NOT NULL), ARRAY[]::text[]) AS update_columns
    FROM pg_trigger tg
    JOIN pg_proc p ON p.oid = tg.tgfoid AND p.pronamespace = 'public'::regnamespace
                  AND p.proname IN ('forbid_change', 'restrict_update_to_columns')
    JOIN pg_class c ON c.oid = tg.tgrelid AND c.relnamespace = 'public'::regnamespace
    LEFT JOIN LATERAL unnest(string_to_array(encode(tg.tgargs, 'escape'), '\000')) AS a(col)
           ON p.proname = 'restrict_update_to_columns' AND tg.tgtype & 16 <> 0 AND a.col <> ''
    WHERE NOT tg.tgisinternal AND tg.tgenabled <> 'D'
    GROUP BY tg.tgrelid
  LOOP
    EXECUTE format('REVOKE TRUNCATE ON %s FROM %I', r.tbl, p_app_role);
    IF r.delete_forbidden THEN
      EXECUTE format('REVOKE DELETE ON %s FROM %I', r.tbl, p_app_role);
    END IF;
    IF r.update_forbidden OR cardinality(r.update_columns) > 0 THEN
      EXECUTE format('REVOKE UPDATE ON %s FROM %I', r.tbl, p_app_role);
    END IF;
    IF NOT r.update_forbidden AND cardinality(r.update_columns) > 0 THEN
      EXECUTE format('GRANT UPDATE (%s) ON %s TO %I',
                     (SELECT string_agg(quote_ident(col), ', ' ORDER BY col) FROM unnest(r.update_columns) AS u(col)), r.tbl, p_app_role);
    END IF;
  END LOOP;
END $$;

REVOKE EXECUTE ON FUNCTION seal_append_only_tables(name) FROM PUBLIC, ${app_role};

SELECT seal_append_only_tables('${app_role}');

-- Flyway's own history: the service reads it to check that every migration ran, and can change nothing in it.
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON flyway_schema_history FROM ${app_role};

-- 2. The doors -----------------------------------------------------------------------------------------------------------
-- Each door was a policy that honoured a session setting. They go, and the definer role gets the one policy per table
-- that its functions need; the service's role is granted EXECUTE on the functions and nothing on the tables it has no
-- tenant policy for.
DROP POLICY auth_lookup ON app_user;
DROP POLICY auth_lookup ON user_setup_token;
DROP POLICY worker_claim_select ON job;
DROP POLICY worker_claim_update ON job;
DROP POLICY worker_enqueue_insert ON job;
DROP POLICY worker_due_select ON rule_source;
DROP POLICY worker_due_select ON academic_source;
DROP POLICY worker_queue_select ON audit_unsealed;
DROP POLICY worker_only ON source_host_fetch;
DROP POLICY spend_gate_select ON llm_call;

GRANT SELECT ON app_user, user_setup_token, rule_source, academic_source, audit_unsealed, llm_call TO lexvay_definer;
GRANT SELECT, INSERT, UPDATE ON job TO lexvay_definer;
GRANT SELECT, INSERT, UPDATE ON source_host_fetch TO lexvay_definer;

CREATE POLICY definer_read ON app_user FOR SELECT TO lexvay_definer USING (true);
CREATE POLICY definer_read ON user_setup_token FOR SELECT TO lexvay_definer USING (true);
CREATE POLICY definer_read ON rule_source FOR SELECT TO lexvay_definer USING (true);
CREATE POLICY definer_read ON academic_source FOR SELECT TO lexvay_definer USING (true);
CREATE POLICY definer_read ON audit_unsealed FOR SELECT TO lexvay_definer USING (true);
CREATE POLICY definer_read ON llm_call FOR SELECT TO lexvay_definer USING (true);
CREATE POLICY definer_all ON job FOR ALL TO lexvay_definer USING (true) WITH CHECK (true);
CREATE POLICY definer_all ON source_host_fetch FOR ALL TO lexvay_definer USING (true) WITH CHECK (true);

-- Hosts are shared by every tenant and hold nothing of a tenant's; only the functions below touch the table.
REVOKE ALL ON source_host_fetch FROM ${app_role};

-- Sign-in: the tenant is not known yet. The hash is returned for the one account asked for, never for a list.
CREATE FUNCTION auth_find_login(p_email text)
RETURNS TABLE (id uuid, tenant_id uuid, email text, display_name text, role text, password_hash text, security_stamp integer)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  SELECT u.id, u.tenant_id, u.email, u.display_name, u.role, u.password_hash, u.security_stamp
  FROM public.app_user u
  WHERE u.email = p_email AND u.active
$$;

-- Setting a first password: the code is looked up by the hash of what the person typed; unknown, used and expired are
-- the same empty answer.
CREATE FUNCTION auth_find_setup_code(p_token_hash text)
RETURNS TABLE (id uuid, tenant_id uuid, user_id uuid, email text, token_hash text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  SELECT t.id, t.tenant_id, t.user_id, u.email, t.token_hash
  FROM public.user_setup_token t JOIN public.app_user u ON u.id = t.user_id
  WHERE t.token_hash = p_token_hash AND t.used_at IS NULL AND t.expires_at > now()
$$;

-- The job poller claims the oldest job whose time has come, or one left running for over ten minutes, in any tenant
-- (D-013). The claimed job's stage then runs under that job's tenant.
CREATE FUNCTION worker_claim_job() RETURNS SETOF job
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  UPDATE public.job SET status = 'RUNNING', locked_at = now(), attempts = attempts + 1
  WHERE id = (
      SELECT id FROM public.job
      WHERE (status = 'QUEUED' AND run_after <= now())
         OR (status = 'RUNNING' AND locked_at < now() - interval '10 minutes')
      ORDER BY created_at
      LIMIT 1
      FOR UPDATE SKIP LOCKED)
  RETURNING *
$$;

CREATE FUNCTION worker_queued_job_count() RETURNS bigint
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  SELECT count(*) FROM public.job WHERE status = 'QUEUED'
$$;

-- The schedulers queue one job for every source that is due, in every tenant, unless one is already waiting or running.
CREATE FUNCTION worker_enqueue_due_rule_sources() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  WITH queued AS (
    INSERT INTO public.job (tenant_id, type, entity_id, payload)
    SELECT rs.tenant_id, 'CHECK_RULE_SOURCE', rs.id, jsonb_build_object('ruleSourceId', rs.id)
    FROM public.rule_source rs
    WHERE rs.active AND rs.access_status = 'PERMITTED' AND rs.next_check_at <= now()
      AND NOT EXISTS (SELECT 1 FROM public.job j WHERE j.type = 'CHECK_RULE_SOURCE' AND j.status IN ('QUEUED', 'RUNNING')
                      AND j.entity_id = rs.id)
    RETURNING id)
  SELECT count(*)::integer FROM queued
$$;

CREATE FUNCTION worker_enqueue_due_academic_sources() RETURNS integer
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  WITH queued AS (
    INSERT INTO public.job (tenant_id, type, entity_id, payload)
    SELECT s.tenant_id, 'SYNC_ACADEMIC_SOURCE', s.id, jsonb_build_object('academicSourceId', s.id)
    FROM public.academic_source s
    WHERE s.active AND s.next_sync_at <= now()
      AND NOT EXISTS (SELECT 1 FROM public.job j WHERE j.type = 'SYNC_ACADEMIC_SOURCE' AND j.status IN ('QUEUED', 'RUNNING')
                      AND j.entity_id = s.id)
    RETURNING id)
  SELECT count(*)::integer FROM queued
$$;

-- The audit sealer finds the tenants with entries waiting, then seals each one as that tenant.
CREATE FUNCTION audit_tenants_with_queue() RETURNS SETOF uuid
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  SELECT DISTINCT tenant_id FROM public.audit_unsealed
$$;

-- The spend gate adds up what was recorded this month across every tenant, because the budget belongs to the
-- deployment's one provider account. Totals only, never the stored input or output.
CREATE FUNCTION spend_gate_metered_usage(p_scripted_model text)
RETURNS TABLE (model text, input_tokens bigint, output_tokens bigint)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  SELECT c.model, coalesce(sum(c.input_tokens), 0)::bigint, coalesce(sum(c.output_tokens), 0)::bigint
  FROM public.llm_call c
  WHERE c.created_at >= date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' AND c.model <> p_scripted_model
    AND coalesce(c.request ->> 'metered', 'true') = 'true'
  GROUP BY c.model
$$;

-- What each host has been asked and told (RG-2): the request slots, the holds and the cached robots.txt. A slot is taken
-- under the row's lock, which the caller's transaction holds for a few statements and never across a fetch.
CREATE FUNCTION source_host_reserve(p_host text, p_min_interval_seconds double precision) RETURNS double precision
LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
  wait_seconds double precision;
BEGIN
  INSERT INTO public.source_host_fetch (host) VALUES (p_host) ON CONFLICT (host) DO NOTHING;
  SELECT coalesce(extract(epoch FROM greatest(h.last_fetch_at + p_min_interval_seconds * interval '1 second', h.hold_until) - now()), 0)::float8
  INTO wait_seconds
  FROM public.source_host_fetch h WHERE h.host = p_host FOR UPDATE;
  IF wait_seconds > 0 THEN
    RETURN wait_seconds;
  END IF;
  UPDATE public.source_host_fetch SET last_fetch_at = now() WHERE host = p_host;
  RETURN 0;
END $$;

CREATE FUNCTION source_host_hold(p_host text, p_wait_seconds double precision) RETURNS void
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  INSERT INTO public.source_host_fetch (host, hold_until) VALUES (p_host, now() + p_wait_seconds * interval '1 second')
  ON CONFLICT (host) DO UPDATE SET hold_until = greatest(public.source_host_fetch.hold_until, EXCLUDED.hold_until)
$$;

CREATE FUNCTION source_host_fresh_robots(p_host text, p_max_age_seconds bigint)
RETURNS TABLE (robots_status integer, robots_body text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  SELECT h.robots_status, h.robots_body FROM public.source_host_fetch h
  WHERE h.host = p_host AND h.robots_fetched_at > now() - p_max_age_seconds * interval '1 second'
$$;

CREATE FUNCTION source_host_save_robots(p_host text, p_status integer, p_body text) RETURNS void
LANGUAGE sql VOLATILE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
AS $$
  INSERT INTO public.source_host_fetch (host, robots_status, robots_body, robots_fetched_at) VALUES (p_host, p_status, p_body, now())
  ON CONFLICT (host) DO UPDATE SET robots_status = EXCLUDED.robots_status, robots_body = EXCLUDED.robots_body,
                                   robots_fetched_at = EXCLUDED.robots_fetched_at
$$;

-- Owned by the role nobody can log in as, executable by the service's role only. A new owner needs CREATE on the schema
-- while the functions are handed over, and does not keep it.
GRANT CREATE ON SCHEMA public TO lexvay_definer;
DO $$
DECLARE
  f regprocedure;
BEGIN
  FOR f IN
    SELECT p.oid::regprocedure FROM pg_proc p
    WHERE p.pronamespace = 'public'::regnamespace AND p.prosecdef AND p.proowner = (SELECT oid FROM pg_roles WHERE rolname = current_user)
  LOOP
    EXECUTE format('ALTER FUNCTION %s OWNER TO lexvay_definer', f);
    EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC', f);
    EXECUTE format('GRANT EXECUTE ON FUNCTION %s TO ${app_role}', f);
  END LOOP;
END $$;
REVOKE CREATE ON SCHEMA public FROM lexvay_definer;
