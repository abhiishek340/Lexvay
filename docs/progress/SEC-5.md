## SEC-5 — Database privilege separation

Branch `sec-db-privileges`, migration V039, decisions D-792 to D-799 in `docs/decisions/SEC-5.md`. Folded into `PROGRESS.md` by
the orchestrator when the item merges.

## Built

- **Migrations out of the service** (D-792): `java -jar app.jar migrate` applies them as the schema owner and exits; the service
  validates only (`FlywayValidationOnly`, `ignore-migration-patterns: "*:future"`) as the application role and holds no owner
  credentials. `make db-migrate` (run by `make dev`, `make dev-backend`, `make seed`), `stack_migrate_database` (`make e2e`,
  `make eval`), a `migrate` compose service (the `app` profile, `scripts/smoke.sh`), the Dockerfile entry point passing its
  arguments, and the Testcontainers base class migrating once as the owner.
- **Append-only privileges** (D-793, V039): `seal_append_only_tables` derives the tables from the `forbid_change` and
  `restrict_update_to_columns` triggers and revokes UPDATE, DELETE and TRUNCATE from the application role, re-granting UPDATE on
  the columns the trigger allows; `flyway_schema_history` is read-only to the service.
- **Doors as functions** (D-794, D-795, V039): twelve SECURITY DEFINER functions owned by the NOLOGIN role `lexvay_definer`, each
  with `search_path` pinned: `auth_find_login`, `auth_find_setup_code`, `worker_claim_job`, `worker_queued_job_count`,
  `worker_enqueue_due_rule_sources`, `worker_enqueue_due_academic_sources`, `audit_tenants_with_queue`,
  `spend_gate_metered_usage` and four `source_host_*`. Every flag policy is dropped. The seven repositories call the functions.
  `01-roles.sh` creates the role.
- **Infrastructure** (D-796): a `migrate` ECS task definition with the owner secret; the service's task has the application
  password only; the owner secret and the RDS administrator secret sit under a new admin KMS key whose policy denies the service's
  roles; outputs for the owner secret and the migration task.
- **Docs**: `docs/OPERATIONS.md` ("Database roles and migrations", the AWS paragraph, the run and configuration sections).

## Tests

- `Rule5_AppendOnlyPrivilegesTest` (new): every append-only table found in the catalogue, `has_table_privilege` and
  `has_column_privilege` for the application role; the migration history; the helper not callable by the service.
- `Rule7_SessionFlagsOpenNothingTest` (new): with each of the three flags set as the application role, no tenant's hash, job,
  source, queue entry or model call is readable or changeable; sign-in finds the one account; every definer function is owned by
  the NOLOGIN role with `search_path` pinned; no policy reads a session setting.
- `MigrationValidationTest` (new): a scratch database migrated by the step is accepted when ahead of the jar and refused when a
  migration is missing; the service cannot write the history.
- `stack.tftest.hcl` (three new runs): no owner credentials in the service, a migration task with them, the admin key's denial.
- Rewritten: the Rule 7 tests for setup tokens, the audit queue and the host table; the host and robots tests; the Rule 5 and 6
  trigger tests, which run as the owner so that the triggers are still proved on their own.

## Not done

- The `lexvay.tenant_id` session setting is still set by the service itself, so a compromised service can still act as any
  tenant within its privileges (D-798): a per-tenant credential or a database-verified claim is an architecture decision.
- Terraform is validated and tested offline only; nothing was planned or applied.
