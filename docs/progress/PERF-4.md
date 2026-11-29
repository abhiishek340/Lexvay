# PERF-4 progress

Branch `perf-index-usage-stable`. Decisions D-840 to D-842 in `docs/decisions/PERF-4.md`. Evidence class: local runs of
`IndexUsageTest` on PostgreSQL 18.7 (Testcontainers) and the failed CI log of run 46259774715, attempt 1. No cost: no paid service,
no model call, no cloud resource. No migration.

## Done

- **Cause found.** Failed run: the withdrawal lookup used `academic_tombstone_tenant_idx` instead of the unique key. The two are close
  in cost at the seed's size for the measured tenant (7 to 19 rows of about 1 200) and the planner's choice follows the physical order
  of the table, which the seed's insert does not fix. Reproduced locally by grouping the rows by tenant (correlation 1.0).
- **Fix.** `PerfSeed.addWithdrawalVolume` adds 2 000 withdrawals to the measured tenant and clusters the table by tenant (the worst
  order for the key); `IndexUsageTest` calls it after `addAcademicExports`. The expectation is unchanged.
- **Docs.** `docs/PERF.md`, Withdrawals section.

## Proof

Six runs of `cd backend && ./mvnw test -Dgroups=perf -DexcludedGroups=none -Djacoco.skip=true -Dtest=IndexUsageTest` after the fix, all
`Tests run: 1, Failures: 0, Errors: 0`, exit 0 (131 s, 137 s, 135 s, run 4, 210 s, 202 s; run 4 overlapped with run 3 by mistake, so
runs 5 and 6 followed it alone). Before the fix, the failed CI run shows the tenant index chosen; locally the same plan was
reproduced by clustering the table by tenant, and not once after the fix.
