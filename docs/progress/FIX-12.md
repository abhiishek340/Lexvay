# FIX-12 progress

## Done
- `frontend/playwright.config.ts`: `reuseExistingServer` is false unless `LEXVAY_E2E_REUSE_SERVER=1`; the dev server gets
  `CI=1`, which makes the Angular CLI skip its persistent cache (D-685, D-686).
- `scripts/e2e.sh`: keeps Playwright's exit status and, on failure, names the slot, the web and backend ports and how to
  find the owner of a busy port.
- `scripts/lib/e2e-isolation-test.sh`, run by `make test-scripts`: the config's reuse and `CI` settings, and a leftover
  HTTP server on the web port failing the run with "is already used" before any test executes.
- `CLAUDE.md`: one note on `LEXVAY_E2E_REUSE_SERVER` and the cache-free dev server.
- `frontend/e2e/rules.spec.ts`: Tab instead of Escape after typing the effective date (D-687).

## Evidence
- Leftover server, old setup: with the old config and an HTTP server on the web port, Playwright reused it and started
  running specs against it (the run had to be stopped by hand). New setup: it fails at once with "is already used".
- Stale cache, old setup: not reproduced. A warm cache from an older commit's sources, then main's sources, served the
  same application strings as a cache-free run; a same-size edit with the modification time restored and a no-op edit
  while serving were also built correctly. What was found: in a git worktree the compiler cache is the main checkout's
  (`<main>/frontend/.angular/cache/22.3.0/frontend/dev-server/.tsbuildinfo`), shared by all checkouts and the owner's
  preview; running `ng serve` in a worktree changed its modification time, and running it with `CI=1` did not.
- New setup on the same sequence: no cache file is read or written (modification times unchanged), so no stale state can
  be built.
- Cost: the dev server loads dependencies unbundled (no Vite prebundle). Full suite on slot 8: 63 passed, 8 skipped,
  5.8 minutes, with the Tab change; two tests in `rules.spec.ts` failed without it.

## Tests
`make test-scripts` exit 0, `make frontend-test` exit 0 (55 files, 458 tests), `LEXVAY_E2E_SLOT=8 make e2e` exit 0
(63 passed, 8 skipped), all run on the branch after merging origin/main.

## Remaining unknowns
- The shared compiler cache can still go stale for `ng serve` and `ng test` run by hand in a worktree; this item covers
  end-to-end runs only.
- The date picker's Escape behaviour before the calendar opens (D-687) is unchanged for people.
