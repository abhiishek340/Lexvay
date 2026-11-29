import { defineConfig, devices } from '@playwright/test';

/** End-to-end tests run against the isolated, seeded stack started by scripts/e2e.sh; ports come from its slot. */
const webPort = process.env['LEXVAY_E2E_WEB_PORT'] ?? '4300';
/** Debugging only: reuse a dev server already listening on the slot's web port instead of failing fast. */
const reuseServer = process.env['LEXVAY_E2E_REUSE_SERVER'] === '1';

export default defineConfig({
  testDir: './e2e',
  timeout: 90_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: `http://localhost:${webPort}`,
    trace: 'retain-on-failure',
    ...devices['Desktop Chrome'],
  },
  // Every spec shares one seeded stack, and a jurisdiction can be signed once. The register, records and report check
  // specs read the California signature that review-and-sign.spec.ts records, so they run after the rest of the suite. The
  // setup spec creates a second program, after which the home screen lists programs instead of opening the only one, so it
  // runs after the rest. The catalog spec makes a third program (UX-3) and leaves a proposal undecided; the academic spec
  // brings in a program from an export (UX-2) and opens that proposal's Reject in its footer check, so it runs after them. The privacy spec (PRIV-1) uploads held documents into the catalog spec's program and runs after them; the hidden text spec (SEC-11) adds one more document there and runs last of all.
  projects: [
    { name: 'suite', testIgnore: /(register|records|report-check|setup|catalog|academic|privacy|hidden-text)\.spec\.ts$/ },
    { name: 'register', testMatch: /register\.spec\.ts$/, dependencies: ['suite'] },
    { name: 'records', testMatch: /(records|report-check)\.spec\.ts$/, dependencies: ['suite'] },
    { name: 'setup', testMatch: /setup\.spec\.ts$/, dependencies: ['register', 'records'] },
    { name: 'catalog', testMatch: /catalog\.spec\.ts$/, dependencies: ['setup'] },
    { name: 'academic', testMatch: /academic\.spec\.ts$/, dependencies: ['catalog'] },
    { name: 'privacy', testMatch: /privacy\.spec\.ts$/, dependencies: ['academic'] },
    { name: 'hidden', testMatch: /hidden-text\.spec\.ts$/, dependencies: ['privacy'] },
  ],
  webServer: {
    command: `npm start -- --port ${webPort} --proxy-config proxy.e2e.conf.mjs`,
    url: `http://localhost:${webPort}`,
    // A server left on this port by an earlier run or another checkout would serve that checkout's code, so a busy port is an error.
    reuseExistingServer: reuseServer,
    // CI makes the Angular CLI skip its persistent build cache (cli.cache.environment defaults to "local", see
    // @angular/build normalize-cache.js). In a git worktree that cache lives in the main checkout and is shared by every
    // checkout, so a run could build another checkout's stale sources. Only this dev server gets the variable.
    env: { CI: '1' },
    timeout: 180_000,
  },
});
