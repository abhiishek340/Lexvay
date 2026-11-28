# FIX-12 decisions

## D-685 A busy web port fails the run
`frontend/playwright.config.ts` sets `webServer.reuseExistingServer` from `LEXVAY_E2E_REUSE_SERVER === '1'`; it is
`false` otherwise. A dev server left on the slot's web port by an earlier run or another checkout used to be reused
without a word, so the tests ran against that server's code. Now Playwright stops with its own error ("... is already
used, make sure that nothing is running on the port/url ..."), and `scripts/e2e.sh` adds a message that names the slot
and both ports, how to find the owner (`lsof`), and that the owner is stopped only by whoever started it, then exits
with Playwright's status. The variable is for local debugging only and is not set in CI.
`scripts/lib/e2e-isolation-test.sh` (part of `make test-scripts`) starts an HTTP server on a free port and requires the
run to fail with "is already used" and no test to execute.

## D-686 The e2e dev server runs with `CI=1`, which turns the Angular disk cache off
Angular 22.3.0 has no environment variable that disables the cache directly. The supported switches are the workspace
settings `cli.cache.enabled`, `cli.cache.environment` and `cli.cache.path` (`@angular/cli/lib/config/schema.json`,
lines 77-100). They are read in `@angular/build/src/utils/normalize-cache.js`:
- line 82: `environment` defaults to `'local'`;
- line 83: `isCI` is `CI === '1'` or `CI` equal to `true` (any case);
- lines 85-93: with environment `local` the cache is enabled only when `isCI` is false.

So `CI=1` disables the persistent cache with the workspace file unchanged. `playwright.config.ts` passes it in
`webServer.env`, which Playwright merges over `process.env` for the dev-server process only
(`playwright/lib/runner/index.js`, `_startProcess`: `env: {...process.env, ...this._options.env}`). Developers'
`npm start` and the owner's preview of the main checkout do not get it. GitHub Actions already sets `CI=true`, so CI has
always run without this cache. The alternative, `cli.cache.enabled: false` in `angular.json`, would change every
developer's `npm start`; `cli.cache.path` cannot be set per run.

Why this is the cache to switch off: in a git worktree `getCacheBasePath` (same file, lines 23-52, `commondir` branch at
lines 40-48) resolves the relative `.angular/cache` path to the main checkout's directory. The compiler state
(`builders/application/execute-build.js:138`: `new SourceFileCache(cacheOptions.enabled ? cacheOptions.path : undefined)`)
is therefore kept in `<main checkout>/frontend/.angular/cache/22.3.0/frontend/<builder>/.tsbuildinfo`, shared by every
worktree and by the owner's preview, while only the Vite dependency cache (`builders/dev-server/vite/server.js:143`,
`localPath`) stays in the checkout. Observed on this machine: after `ng serve` in a worktree the main checkout's
`dev-server/.tsbuildinfo` modification time changed and the worktree's own cache held only `dev-server/vite`; after a run
with `CI=1` neither changed.

With the cache off the dev server also stops prebundling dependencies (`builders/dev-server/options.js:109`:
`prebundle: cacheOptions.enabled && ...`), so PrimeNG and Angular modules load unbundled. That is the same mode CI has
always used, and it is slower. It exposed one timing assumption in `e2e/rules.spec.ts` (see D-687).

## D-687 One test line changed, and what was not done
`rules.spec.ts` `fillVersion` pressed Escape after typing the effective date to close the date picker's calendar. With
the dev server unbundled the calendar had not opened yet, so Escape reached the dialog and closed it, and the two rule
tests that enter a version failed (`locator.fill ... element was detached from the DOM`; the second then found the
first test's leftovers). It now presses Tab, which leaves the field and closes the calendar if it is open, in either
speed. The same two tests passed with the cache on and failed with `CI=1`, and also failed with `cli.cache.enabled:
false` in `angular.json` and `CI` unset, which shows the cause is the missing prebundle, not the variable. The keyboard
handling of the date picker itself (`keepOpenWhenEscapeWasTaken` in `new-rule-version.ts`) is untouched; if Escape in
the dialog before the calendar opens should be safe for people too, that is a product question for the owner of that
screen.

Not done: deleting `.angular/cache` from the script (a supported switch exists), and `ng test` (`make frontend-test`),
which uses the same shared cache for `unit-test/vitest-module-cache`; this item is about end-to-end runs. The main
checkout's cache directory is left as it is.
