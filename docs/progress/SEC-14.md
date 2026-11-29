## SEC-14 — The surfaces SEC-4 deferred (PR to be numbered)

Branch `sec-deferred-surfaces`. Evidence class: unit and integration tests, local runs (loopback only, no paid service, no host
contacted), and a Linux container run for the tests that touch the file system and the HTTP server. Decisions:
`docs/decisions/SEC-14.md` (D-808 to D-816). The threat model, `docs/SECURITY.md`, is updated, with a new section 6 on jobs. No
migration (V035 is JOB-1, V036 AC-2d) and no dependency. The branch contains SEC-4 (#85) until it merges.

## What was done

| # | Deferred item (SEC-4) | Owner's decision | Done | Test |
|---|---|---|---|---|
| 1 | DNS rebinding between the guard and the connect | Connect to the checked address; TLS verification stays | `UrlPolicy.allowedAddresses`, `PinnedHosts`, `PinnedResolverProvider` (JVM resolver SPI), pin per request and hop in `JdkHttpFetcher`; no dependency; the URL keeps its host name, so SNI, `Host` and certificate checking are the JDK's (D-808) | `JdkHttpFetcherTest.theConnectionGoesToTheCheckedAddressWhateverTheNameResolvesToLater`, `everyHopOfARedirectIsPinnedToItsOwnCheckedAddresses`, `PinnedHostsTest` (4), `SsrfGuardTest.theAddressesItCheckedAreTheOnesItReturns` |
| 2 | No deadline for any job | A per-type deadline; the job fails, is recorded, frees the thread; SFTP honours it | `JobRunner` runs the handler on a worker and waits `lexvay.jobs.deadline`; interrupt, `JOB_FAILED`, `onFailed`, rollback of a late finisher; `JobDeadline.check()` in the SFTP read loop and before commit (D-809, D-814) | `JobRunnerTest` (5 new), `SftpSyncTest.aReadPastTheDeadlineOfTheJobStopsInsteadOfGoingOn` |
| 3 | One drop root for all tenants | `<root>/<tenant-id>/...`, server-resolved, no leak of another's id or names; migration path in OPERATIONS | `DropFolderConnector.tenantFolder`; evaluation lab and e2e suite use the tenant folder; OPERATIONS "Move drop folders under their organisation" (D-810) | `DropFolderConnectorTest` (3 new); the academic tests now use `<root>/<tenant>/<folder>`; `e2e/academic.spec.ts` |
| 1b | The pinning must not fail open (review) | Probe at start; refuse fetching, the scheduler and report health when it is not in force; every stack runs the extracted jar | `DnsPinning`, `DnsPinningHealth`, `PinnedResolverProvider.PROBE_HOST`; `stack_package_backend` extracts; `stack_require_dns_pinning` in `scripts/e2e.sh` (D-816) | `DnsPinningTest` (4), `JdkHttpFetcherTest.nothingIsFetchedWhereDnsPinningIsNotInForce`, `scripts/lib/stack-jar-test.sh`; the e2e run itself |
| 4 | SFTP hosts on private networks | Allowed, for hosts an ADMIN registered with a pinned key; risk accepted in SECURITY.md; no code | Written in SECURITY.md 1.2 and D-811 | none: no code change |
| 5 | PDF stream inflation | `MemoryUsageSetting` mixed from one setting; a PDF over it fails ingestion cleanly | Applied (`lexvay.pdf.max-memory`), **and** found not to bound decoded streams: measured OOM at 1.2 GB decoded on a 512 MB heap with it in force. So the same setting drives `requireBoundedPdfStreams`, which counts Flate expansion before PDFBox is called (D-812) | `ContentLimitsTest` (4 new), `ContentLimitsTest.theStreamCacheOfAPdfFailsPastItsLimit` |
| 6 | Directory swapped during a read | By descriptor where Java allows, or re-check after open; else accepted as Low | Java cannot; the path is re-checked after the read (real path and device/inode); the out-and-back swap accepted (D-813) | `DropFolderConnectorTest` (2 new) |

## For the orchestrator

- **Item 5 is not what was asked for, because what was asked for does not do the job** (D-812): PDFBox's `MemoryUsageSetting` bounds the
  copies PDFBox makes, not the size of a decoded stream. I applied it and measured it (an object stream of 1.2 MB expanding to 1.2 GB
  ended in `OutOfMemoryError` with the setting in force; a 40 MB one loaded under a 1 MB total), then added the decoded-size check that
  does bound the case. It does not cover a stream whose first filter is not Flate. Accept it, or replace it with a parser in a
  separate process.
- Item 4 changed no code, as decided; the risk is stated in SECURITY.md 1.2.
- Operators moving an existing installation need the steps in OPERATIONS; a sync of a source whose organisation has no folder under
  the drop root fails with a message that points at them.

## Tests

New: `PinnedHostsTest`; cases in `JdkHttpFetcherTest`, `SsrfGuardTest`, `JobRunnerTest`, `SftpSyncTest`, `DropFolderConnectorTest`,
`ContentLimitsTest`; `TestDocuments.pdfWithExpandingStreams`. The academic tests create their folders under the tenant folder.

## Results

Run on this machine, 2026-11-28 and 29:
- `make backend-test`, after the last merge of main: exit 0, Tests run: 2252, Failures: 0, Errors: 0, Skipped: 0.
- `make frontend-test` after the last merge: exit 0, 61 files, 522 tests passed.
- `LEXVAY_E2E_SLOT=6 make e2e` after the last merge: exit 0, 74 passed, 8 skipped.
- The tests that touch the resolver, the file system and the HTTP server (`PinnedHostsTest`, `JdkHttpFetcherTest`,
  `DropFolderConnectorTest`, `ContentLimitsTest`, `FetchScopeTest`, `SsrfGuardTest`) also pass in an `eclipse-temurin:21-jdk`
  container: 164 tests, 0 failures.

## Review fix: the pinning fails closed (D-816)

After the review: `DnsPinning` probes the JVM's resolver when the application starts; without the pinned resolver fetching is refused,
the rule source scheduler does not start and `/actuator/health` shows `dnsPinning` DOWN. Every stack script runs the extracted jar, and
`scripts/e2e.sh` fails unless the backend log says `DNS pinning is active`. Results, run on this machine after it:
- `make backend-test`: exit 0, Tests run: 2257, Failures: 0, Errors: 0, Skipped: 0.
- `make test-scripts`: exit 0 (the new `scripts/lib/stack-jar-test.sh`: 11 checks, with the existing suites).
- `LEXVAY_E2E_SLOT=6 make e2e`: exit 0, 74 passed, 8 skipped, from the extracted jar, with the log assertion in force.
