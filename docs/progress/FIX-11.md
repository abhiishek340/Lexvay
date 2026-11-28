## FIX-11 — A source that has never been read is not "Current"

Branch `fix-source-health`, decisions D-661 and D-662 in `docs/decisions/FIX-11.md`. No migration. Branched from
`origin/ux-sources` (PR #67) and merged with `origin/main` once #67 had merged. End-to-end slot 7.

### Spec points
1. HEALTHY needs `lastSuccessAt`; none is STALE after BLOCKED, UNREVIEWED, SUSPECT and FAILING. The `createdAt` fallback
   and `Facts.createdAt` are removed, and the overview query no longer selects `created_at`.
2. The overview notice follows, because it calls the same `SourceHealth.of` (the rule was never duplicated in SQL). The
   seeded Colorado source stays "Source stale" (D-661).
3. The Sources view says "Not read yet" for STALE with no `lastSuccessAt` (D-662).
4. Tests: `SourceHealthTest` (never read and checked, never read and unchecked, read within and outside twice the
   interval, never read with the more specific problems), `SourceHealthApiTest` (list, first check failed, overview
   notice for a never-read source, notice and list agree), `source-view.spec.ts` (the word table), and
   `e2e/sources.spec.ts` (the seeded source reads "Not read yet" once permitted).
   Existing API tests that counted a freshly registered source as current now record a read first.
