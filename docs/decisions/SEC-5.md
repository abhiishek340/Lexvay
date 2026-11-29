### SEC-5 — Database privilege separation (D-792 to D-799)

Work item SEC-5 in `docs/PANEL-2026-11-28.md` (P0, from the advisory panel's security review). Folded into `DECISIONS.md` by the
orchestrator when the item merges. Migration V039 (the number is taken last, before the push).

The finding: Flyway ran at start-up, so every service task held the schema owner's password, which can switch off row-level
security and triggers; the service's role could UPDATE and DELETE rows of the append-only tables and relied on a trigger to
refuse; and three session settings (`lexvay.auth_lookup`, `lexvay.worker`, `lexvay.spend_gate`) opened cross-tenant reads
to any statement of the service's role that set them. Rules 5, 7 and 9 then held only while the service was not compromised.

**D-792 — Migrations run in a step of their own; the service only validates.** `java -jar app.jar migrate`
(`DatabaseMigration`, called by `LexvayApplication.main` before Spring starts) applies the pending migrations with Flyway as the
schema owner, prints the count and exits; a failure is a non-zero exit. It reads `LEXVAY_DB_URL`, `LEXVAY_DB_OWNER_USER`,
`LEXVAY_DB_OWNER_PASSWORD` and `LEXVAY_DB_APP_USER` (the development defaults of `docker-compose.yml` when unset; a deployment
sets all four). The service's `spring.flyway` has no owner credentials any more: a `FlywayMigrationStrategy`
(`FlywayValidationOnly`) makes Spring Boot call `validate()` instead of `migrate()`, with the application role's own
connection, so the service refuses to start when a migration of its jar is not applied or has changed. The configuration
ignores the pattern `*:future`: a database ahead of the jar (a rolling deployment, a rollback to the previous image after the
step ran) starts. The application role has SELECT on `flyway_schema_history` and nothing else (D-793). Where the step runs:
`make db-migrate` (which `make dev`, `make dev-backend` and `make seed` run first), `stack_migrate_database` in
`scripts/lib/stack.sh` (`make e2e`, `make eval`), a `migrate` service of docker compose's `app` profile that `app` waits for
(and `scripts/smoke.sh` runs), the `migrate` ECS task definition (D-796), and `AbstractDatabaseTest`, which migrates the
Testcontainers database once as the owner right after it starts, exactly as a deployment does. The Dockerfile's entry point
passes its arguments on (`"$@"`), so the same image runs the step. The migrations that grant or revoke privileges receive the
application role's name as the Flyway placeholder `app_role` (it is `LEXVAY_DB_APP_USER`), so the role name stays
configurable.

**D-793 — The service's role cannot change what the triggers keep append-only; the list is read from the catalogue.**
`seal_append_only_tables(app_role)` (V039) reads every row trigger of `forbid_change()` and `restrict_update_to_columns()` in
`public` from `pg_trigger`: for a table with `forbid_change` on UPDATE it revokes UPDATE (table and every column), on DELETE it
revokes DELETE; for a table with `restrict_update_to_columns` it revokes UPDATE and grants UPDATE on exactly the columns named
in the trigger's arguments; it revokes TRUNCATE on all of them (never granted, now stated). The function is run in V039 and is
the call every later migration that adds an immutable table must make (`SELECT seal_append_only_tables('${app_role}')`; it is
idempotent). Nobody lists tables by hand, so one added later is caught: `Rule5_AppendOnlyPrivilegesTest` rediscovers the tables
from the catalogue and checks `has_table_privilege` and `has_column_privilege` for each (UPDATE and DELETE false, TRUNCATE false,
and the allowed columns exactly those of the trigger), and fails for a table whose migration forgot the call. The application
role also loses INSERT, UPDATE and DELETE on `flyway_schema_history` (default privileges had given it all four). Not covered, by
the spec's own definition: `rule_version` (its trigger, `rule_version_approval_only`, allows one change once) and `requirement`
(editable until approval) are conditional rather than append-only, and the privileges stay. The tests that prove a trigger
refuses an UPDATE or DELETE now run as the owner (`DatabaseAccess.owner()`), so the trigger layer is still tested on its own,
and the privilege layer has its own test.

**D-794 — Sign-in lookups are SECURITY DEFINER functions, not a session flag.** `auth_find_login(email)` returns the one active
account with that email and the seven columns sign-in needs (the password hash among them, as before, for that one account);
`auth_find_setup_code(token_hash)` returns the one open code with its user's email. Both are owned by `lexvay_definer`, a
NOLOGIN role created by `db/initdb/01-roles.sh` (the owner role cannot create roles; it is a member, so migrations can hand
functions over, and holds CREATE on the schema only while they are handed over), run with `SET search_path = pg_catalog, pg_temp`
and fully schema-qualified tables, with EXECUTE for the application role only. The definer role reads through one policy per
table, `FOR SELECT TO lexvay_definer USING (true)`, and a SELECT grant on exactly the tables its functions read. The policies
named `auth_lookup` on `app_user` and `user_setup_token` are dropped, so `set_config('lexvay.auth_lookup', 'on')` opens
nothing. `AppUserRepository.findForLogin` and `SetupTokenRepository.findOpen` call the functions and need no transaction.

**D-795 — Every flag door is a function: the job worker, the schedulers, the sealer, the spend gate and the host table.** The
brief named sign-in, the two schedulers' due reads and job enqueue; the same flag guarded more doors, and leaving any one of
them would have left `set_config('lexvay.worker', 'on')` open, so all were replaced and every flag policy is dropped:
`worker_claim_job()` (the claim, `SETOF job`, `RETURNING *`, so it follows the table), `worker_queued_job_count()`,
`worker_enqueue_due_rule_sources()` and `worker_enqueue_due_academic_sources()` (the schedulers' INSERT ... SELECT with the due
predicate, returning how many jobs were queued), `audit_tenants_with_queue()` (tenant ids only), `spend_gate_metered_usage(model)`
(totals by model, never the stored input or output; this was the `lexvay.spend_gate` flag of V022, which exposed every tenant's
`llm_call` rows alike), and four functions for the host table (`source_host_reserve`, `source_host_hold`,
`source_host_fresh_robots`, `source_host_save_robots`). The host table is global, has no `tenant_id` and the application role now
has no privilege on it at all; its row lock is held for the function's transaction as before. The statements moved from Java
into the functions; the tenant-scoped paths (a person asking for one check or sync) keep `ENQUEUE` in Java, and the `DUE`
constants, which nothing read any more, are gone. `IndexUsageTest` explains each scheduler function's own statement (read from
`pg_proc.prosrc`) as `lexvay_definer`, so the plan check stays tied to the SQL that runs. `Rule7_SessionFlagsOpenNothingTest`
proves, as the application role with each flag set: no password hash of any tenant is readable, no job, source, queue entry or
model call of another tenant is visible or changeable, no policy reads a session setting directly any more, and every
SECURITY DEFINER function of `public` is owned by `lexvay_definer`, which cannot log in, with its `search_path` pinned.

**D-796 — Infrastructure: a migration task, a secret per role, and a key the service cannot use.** `infra/` (validated and
tested offline, never applied): `aws_ecs_task_definition.migrate` runs the backend image with `command = ["migrate"]` under its own
execution role (`migrate_execution`, which reads `database_owner` and decrypts under the admin key) and a task role with no policy;
the service's task definition drops `LEXVAY_DB_OWNER_USER` and `LEXVAY_DB_OWNER_PASSWORD`. The one `database` secret splits into
`database` (the application role's password, under the data key, as before) and `database_owner` (under the new
`aws_kms_key.admin`, which also encrypts the RDS-managed administrator secret). The admin key's policy delegates to IAM like the
data key's and then denies `kms:Decrypt`, `Encrypt`, `ReEncrypt*`, `GenerateDataKey*` and `CreateGrant` to the service's execution
and task roles, which no policy can grant back; no policy of theirs names the key either. `stack.tftest.hcl` has three new runs:
the service container carries no owner variable or secret and its execution role cannot read the owner's secret or the admin key;
the migration task exists, runs the same image with `migrate`, receives only the owner's password from the owner's secret, and has
its own execution role; the owner and administrator secrets are under the admin key, the application secret under the data key, and
the key policy denies the service's roles. Outputs add `database_owner_secret_arn` and `migrate_task_definition_arn`. For an
existing deployment applying this moves the administrator secret to another key and creates the owner secret anew: a person
plans it, creates `lexvay_definer`, runs the migration task, then deploys the image (`docs/OPERATIONS.md`, "Database roles and
migrations").

**D-797 — Tests.** `AbstractDatabaseTest` migrates once as the owner; `DatabaseAccess` gives the tests that need it the owner
(every privilege, so only a trigger refuses) and the definer (what the functions may do; to arrange queue rows and read the host
table); the application contexts validate only. New: `Rule5_AppendOnlyPrivilegesTest`, `Rule7_SessionFlagsOpenNothingTest`,
`MigrationValidationTest` (a scratch database: accepted when ahead of the jar, refused when a migration is missing, history
unwritable by the service). Rewritten for the new model: `Rule7_UserSetupTokenIsolationTest`, `Rule7_AuditSealIsolationTest`,
`Rule7_SourceHostFetchIsolationTest`, the host and robots tests, and the Rule 5 and Rule 6 trigger tests (now as the owner).

**D-798 — What this does not close, said plainly.** Row-level security keys on `lexvay.tenant_id`, a session setting the service
itself sets on every connection (`TenantAwareDataSource`), so a compromised service can still set it to any tenant and read or
write as that tenant within its table privileges. Closing that needs per-tenant credentials or a signed claim the database
verifies, which is an architecture change for the orchestrator, not part of this item. The functions return a password hash to the
service for the one account asked for, as sign-in needs it. The application role can still INSERT (an append) into the append-only
tables of its own tenant, and the owner role, which only the migration step holds, can still do everything.

**D-799 — Rolling it out.** A database that exists already needs `lexvay_definer` before V039 can run (the migration stops with a
message that names the role and where the script is); `docs/OPERATIONS.md` gives the three statements. A development volume can
be recreated. The ECS service is deployed after the migration task has exited 0, and a migration must work for the previous
version while old and new tasks overlap. The V039 number comes after the migrations in flight (LAW-1/2's V037, PRIV-1's V038); it runs after PRIV-1's new append-only tables exist, so `seal_append_only_tables` covers `document_privacy_event`, `tenant_privacy_setting` and `document_attestation` by reading their triggers, and `Rule5_AppendOnlyPrivilegesTest` checks them.
