## SEC-4 — Security pass over the real-data surfaces (PR to be numbered)

Branch `sec-real-data-surfaces`. Evidence class: unit and integration tests, local runs (loopback only, `FakeLlmClient`, no
paid service, no host contacted). Decisions: `docs/decisions/SEC-4.md` (D-708 to D-715). The threat model is
`docs/SECURITY.md`. No migration was needed; no dependency was added.

## Findings

Severity is the one the finding has where the entry point is reached today. Medium: holds a job thread or the heap for as long
as the attacker likes, or reads where the policy says it must not. Low: bounded harm, or needs an administrator.

| # | Entry point | Issue | Severity | Fix | Test |
|---|---|---|---|---|---|
| 1 | Manifest (`ManifestParser`, schema) | The text patterns of the schema took time quadratic in the length of a string ending in a control character: 40 000 characters 7 s, a 10 MB manifest hours; one hostile file stalls the one job thread for every tenant | Medium | Lookahead plus one loop, the same strings, linear time (D-709) | `ManifestParserTest.aVeryLongNameThatEndsInAControlCharacterIsRefusedAtOnce` |
| 2 | Rule fetch (`FetchScope`) | A path prefix was checked on the raw path, so `/rules/%2e%2e/admin` passed the prefix `/rules/` and the server read `/admin`; also after a redirect | Medium | Percent-decode, backslash as slash, merge runs of slashes, then resolve dot segments (D-710) | `FetchScopeTest` (33 cases), `JdkHttpFetcherTest.aRedirectChainThatChangesHostAndThenUsesADoubleSlashIsCheckedAtEveryHop`, `aDoubleSlashDoesNotLetAHopOutOfItsPrefix`, `theHostThatTheChainChangesToMustBeAllowedToo` |
| 3 | Rule fetch (`SsrfGuard`) | `192.0.0.0/24` (an old cloud metadata address), `198.18.0.0/15`, `240.0.0.0/4` and IPv6 NAT64 and 6to4 forms of internal IPv4 addresses were treated as public | Medium | Added the ranges and the embedded-address forms (D-710) | `SsrfGuardTest.internalAddressesAreRefused` (12 new cases), `publicAddressesAreAllowed` |
| 4 | Rule fetch (`robots.txt` of the host) | A rule with many stars became a regular expression of exponential cost; 40 stars on a 300 character path never finished | Medium | Glob match by pieces, in time proportional to the path (D-711) | `RobotsRulesTest.aRuleWithManyStarsIsMatchedInTimeProportionalToThePath`, `starsMatchAnyRunAndTheAnchorNeedsTheEndOfThePath` |
| 5 | Rule fetch (`robots.txt` storage) | The whole body, up to the 20 MB fetch cap, was stored for the host although only 512 KiB were read | Low | Store `RobotsRules.bounded` (D-711) | `RobotsCheckTest.onlyTheReadablePartOfAHugeRobotsFileIsStored` |
| 6 | Rule fetch (profiles, `DateHints`) | One pass over the whole stored text per matching line, including repeats and dates that do not exist: a 1 MB page of dated lines cost tens of thousands of passes | Low | Skip impossible dates and repeated quotes, at most 50 hints (D-712) | `DateHintsTest.aPageOfThousandsOfDatedLinesYieldsAtMostFiftyHints`, `aLineThatRepeatsIsLookedUpOnce` |
| 7 | Catalog reading (`CatalogReader.row`) | A cell of blanks or separators made the row patterns take time quadratic in its length: 80 000 characters held a thread for over 3 s | Medium | A cell longer than `MAX_TITLE + 100` is not a row (D-712) | `CatalogProfileTest.aHostileCellIsReadInTimeProportionalToItsLength`, `aTitleOfTheLongestSizeWithItsCreditsStillMakesARow` |
| 8 | Drop folder (`DropFolderConnector`) | A hard link to a file outside the root passes every path check (it is a regular file with no symbolic link on the way) and was read | Medium | Refuse a file whose link count is above one (D-713) | `DropFolderConnectorTest.aHardLinkToAFileOutsideTheRootIsNotRead`, `aFileThatWasLinkedTwiceInsideTheRootIsNotReadEither`; `AcademicSyncTest.aHardLinkInTheExportIsNotReadEvenWhenTheHashIsRight` |
| 9 | Export documents (`DocumentApplier`) | No bound on the sum of the files of an export: 20 000 files of 25 MB in one transaction | Medium | `lexvay.academic.max-export-bytes`, default 1 GB; the export is refused whole (D-713) | `AcademicSyncTest.anExportWhoseDocumentsAreLargerTogetherThanTheLimitIsRefusedAndNothingIsApplied`, `anExportWhoseDocumentsFitTheLimitTogetherIsApplied` |
| 10 | Export paths and file names (`ExportPaths`, `DocumentService.requireUsableFile`) | Characters that reorder text (U+202E and its kind) and C1 control characters were allowed in a name, so a name could be shown as another | Low | Refused in both places (D-713) | `DropFolderConnectorTest.aNameThatHidesWhatItIsIsNotARelativePath`, `DocumentFileNameTest` |
| 11 | Every JSON endpoint, the registry import first (`RuleSourceController`) | A request body was read whole whatever its size (the import checked 256 KiB after reading the file) | Medium | `BodySizeFilter`, 2 MB, 413 before reading, a chunked body cut off (D-714) | `BodySizeFilterTest` (6), `RuleSourceImportTest.aBodyBeyondTheRequestLimitIsRefusedBeforeAnythingReadsIt` |
| 12 | Text extraction (`TextExtractor`, scanned PDF) | A page that declares an image of billions of pixels was rendered; the renderer allocates the declared size first | Medium | Refuse above 100 million declared pixels, on the page or in a form, before rendering (D-715) | `TextExtractorOcrTest.aScannedPageThatDeclaresAnImageBeyondTheLimitIsRefusedBeforeItIsRendered` (2), `aScannedPageWithAnImageUnderTheLimitIsStillRead` |

Looked at and found sound: SFTP (pinned host key checked during key exchange with no trust on first use, the key file only from
a `LEXVAY_ACADEMIC_KEY_*` variable, connect, login and idle timeouts, only `lstat` and reads, no command, remote paths checked
as drop paths); manifest nesting and size (the reader's limits, 10 MB, array maxima in the schema); no YAML or archive on any
request path; PDF page count, DOCX inflation, HTML (jsoup, no network, no script, served as `text/plain`); no XXE (Lexvay parses
no XML itself; POI disables external entities); redirects re-checked on every hop; the 20 MB body cap and 30 s total; no
decompression (no `Accept-Encoding` is sent); the registry import (administrator only, audited, 256 KiB, UNREVIEWED, no resolved
host, fixed fields); the decision and proposal endpoints (roles, RLS on all new tables by `Rule7_EveryTableHasPolicyTest`, audit
by `Rule9_AuditCoverageTest`, a proposal decided once); output: `frontend/src` has no `innerHTML`, `bypassSecurityTrust*`,
`DomSanitizer`, `eval` or `document.write` (the only matches are a comment in `document-viewer.html` and a spec fixture);
links to sources go through Angular's URL sanitiser; CSV formula prefix; evidence package entry names; the security headers.
SEC-4 changed no frontend file.

## Deferred (proposed item SEC-5, each written up in `docs/SECURITY.md`)

| Finding | Why not here | Severity |
|---|---|---|
| DNS rebinding between the guard's lookup and the HTTP client's connect (rule fetch) | Needs a client that connects to the address the guard checked and keeps the host name for TLS and `Host`; the JDK client cannot, so it is a new dependency or a hand-made client. The JVM's lookup cache narrows the window | Medium |
| No deadline for any job: a pinned SFTP server that sends a byte every few seconds keeps the one job thread busy | A cross-cutting change to `JobRunner`, which every handler shares | Low (needs an institution's server) |
| Tenants share one drop root: tenant A's administrator can point a source at tenant B's folder and read its source id from the refusal, and learn which folder names exist | A change of layout (one folder per tenant) that operators and institutions already follow | Low |
| The host of an SFTP source is not checked against internal addresses | A product decision: some institutions are reached on a private network | Low (administrator only, needs an SSH server with a pinned key) |
| A PDF whose compressed streams inflate far beyond their size is decoded into memory by PDFBox 3.0.8, which has no limit on a decoded stream | Needs a bounded decode in front of PDFBox, or a separate process with a memory limit | Medium |
| A drop folder directory swapped for a link between the check and the open | Needs `openat`-style access Java does not offer; only the writer of the folder can do it, and the export it writes is applied anyway | Low |

CI on Linux found that the JDK `HttpServer` of the redirect-chain test answers 400 to a request target that begins with `//` (macOS answers 200), so the hop was judged by the test's server and not by the fetcher. The test's code was right and its server was wrong: the chain now runs against a plain socket server that answers from the request line alone and records the request targets, so the test also shows that the double slash goes out as written. Reproduced and fixed in an `eclipse-temurin:21-jdk` container; the tests of this item pass there too.

No finding landed in `ChangeService`, the withdrawal code or the Program setup frontend.

## Tests

New: `FetchScopeTest`, `BodySizeFilterTest`, `DocumentFileNameTest`; cases in `ManifestParserTest`, `SsrfGuardTest`,
`RobotsRulesTest`, `RobotsCheckTest`, `DateHintsTest`, `CatalogProfileTest`, `DropFolderConnectorTest`, `AcademicSyncTest`,
`TextExtractorOcrTest`, `RuleSourceImportTest`; `TestDocuments.scannedPdfDeclaring`; two scenarios of `EndpointLatencyTest`
(`GET /programs/{id}/proposals`, `GET /programs/{id}/evidence-manifest`). Each fix's tests were run against the code before the
fix and failed (findings 1, 4, 7 by timeout; 2, 3, 5, 8, 10, 12 by assertion; 6, 9 and 11 need a new type or property, so they
fail to compile there, which is a failure of another kind).

## Results

Run on this machine, 2026-11-28, on the branch merged with `origin/main` at 349b165:
- `make backend-test`: exit 0, Tests run: 2183, Failures: 0, Errors: 0, Skipped: 0.
- `make frontend-test`: exit 0, 61 files, 503 tests passed.
- `LEXVAY_E2E_SLOT=6 make e2e`: exit 0, 73 passed, 8 skipped.
- `cd backend && ./mvnw test -Dgroups=perf -DexcludedGroups=none -Djacoco.skip=true -Dtest=EndpointLatencyTest`: exit 0, 1 test, 0
  failures. `GET /programs/{id}/proposals` (20 proposals for each of the program's documents, 131 KB) p95 9.46 ms on the seed
  and 4.11 ms with 62 tenants; `GET /programs/{id}/evidence-manifest` p95 10.33 ms and 3.85 ms; one connection each. A first run
  failed on `/programs/{id}/overview` (p95 68 ms) and the three-request program screen while other test stacks were running on
  the machine; neither is touched by this item, and the rerun on an idle machine had them at 11.4 ms and below. The latency test
  seeds the proposals itself now (`PerfSeed.addCatalogProposals`), because without them the new scenario measured an empty list.
- SEC-4 adds no migration, so no number is taken (V035 is JOB-1 and V036 is AC-2d). It changes no `JobHandler`.
