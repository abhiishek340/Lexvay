# PERF-4 decisions (D-840 to D-842)

Work item PERF-4: make `IndexUsageTest` deterministic. Main's `perf` job on 9fc26572 (a docs-only commit) failed with
`indexes ... the planner did not choose: drop them  Expecting empty but was: ["academic_tombstone_source_id_kind_external_id_key"]`;
a rerun of the same commit passed. Evidence class: local runs of PostgreSQL 18.7 in Testcontainers and the CI log of that run.
Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-840 The planner's choice was decided by the physical order of a table of about 1 200 rows, which the seed did not fix.** The
failed run's plan for the withdrawal lookup (`Withdrawal.join`, AC-2d) was `Index Scan using external_ref_entity_idx` on `external_ref`,
then `Index Scan using academic_tombstone_tenant_idx` on `academic_tombstone`; the passing plan ends in the unique key
`academic_tombstone_source_id_kind_external_id_key`. Row-level security adds `tenant_id = current_tenant()` to every statement, and V029
gives every tenant table an index on `tenant_id`, so the planner has two index paths into the tombstone table. The seed gives the
measured tenant only 7 to 19 tombstones (a third of its courses and documents, `PerfSeed.addAcademicExports`), and the table holds
about 1 200 rows. At that size the tenant index reads about as little as the key, and the planner's cost depends on the correlation
of `tenant_id` with the heap order. The seed's `INSERT ... SELECT` is planned from statistics that autovacuum changes while the
load runs, so its insertion order is not fixed. Measured locally on one seeded database, with `ANALYZE` each time: 160 plans with
the heap in its natural order all chose the key, and 40 reseedings of the tombstones with different random choices all chose the
key; with the rows rewritten grouped by tenant (`pg_stats.correlation` of `tenant_id` 1.0) the plan became
`Index Scan using academic_tombstone_tenant_idx ... (cost=0.29..8.51 rows=6)`, the failure of the CI log, in every trial. Neither
the table statistics (the tables are far below the 30 000-row sample of `ANALYZE`, so they are exact) nor a missing `ANALYZE` caused
it: the variation between runs was the order, not the statistics.

The fix is in the seed, not the expectation. `PerfSeed.addWithdrawalVolume` adds 2 000 withdrawals to the measured tenant (an
institution that has exported for years has withdrawn thousands of records), then clusters the table by `tenant_id`, which is the
order that favours the tenant index most. With about 2 000 rows a lookup by tenant reads thousands of rows, so the key wins whatever
the order, and the test now checks that worst order on every run instead of whichever one the load happened to produce. With the
table clustered, 500, 1 000 and 2 000 added rows all chose the key (cost 8.31); no added rows chose the tenant index (8.51). 2 000
leaves a wide margin and adds well under a second to the seed.

**D-841 The unique key stays a kept index that must be chosen; it is not reclassified as a constraint index.** The alternative was to
say that the key only guards uniqueness and the read is fine either way. It is not: with the tenant index the lookup reads every
tombstone of the tenant for each record it looks up (a few at the seed, thousands for a tenant that has used AC-2 for years), so it
grows with the institution's history, where the key reads one entry. The key is the index the withdrawal rule
(`Withdrawal.SAME_RECORD`) is built for, and the expectation that the planner uses it is the one that catches a tenant index winning
at production volume. The expectation is unchanged and no `eitherOf` alternative was added. The unique constraint is untouched.

**D-842 A seeded volume of a measured tenant must be big enough that the intended index wins in the worst physical order.** Any
statement of `IndexUsageTest` that competes with the `tenant_id` index every tenant table has (V002, V029) has two index paths under
row-level security. Where the measured tenant holds only a handful of rows, a seed must not leave the choice to insertion order: it
adds volume for the measured tenant (as `addAuditVolume` does for the audit log) and fixes the order that is worst for the intended
index. `PerfSeed.addWithdrawalVolume` is the first use. `docs/PERF.md` records the rule under Withdrawals.
