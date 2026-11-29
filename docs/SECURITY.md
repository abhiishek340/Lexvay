# Security: threat model of the entry points

Lexvay holds a university's curriculum and the record of people's decisions about it. It holds no student data (product rule 8),
so what an attacker can gain is the integrity of those decisions and the availability of the service, and, between tenants, the
confidentiality of one institution's curriculum from another. This file lists every way outside bytes enter the product, who can
use each, what the attacker controls, what it can touch, and the control that stops it. It was written by SEC-4 (decisions
D-708 to D-715, `docs/progress/SEC-4.md`); the controls of the first four sections (sign-in, sessions, headers, rate limits, audit
seal) are from WS-SEC, SEC-2 and SEC-3 and are only listed here.

How to read a row: **who** can reach the entry point, **controls** what the attacker chooses, **touches** what the entry point can
reach on the server, **stops** the control (with the test that holds it), **residual** what remains.

## 0. What every request passes

| Control | Where | Held by |
|---|---|---|
| Session cookie, CSRF token on every mutation, roles checked per endpoint with `@PreAuthorize` | `SecurityConfig` | `AuthTest`, `SessionSecurityTest`, `Rule1_OnlySignerSignsTest` |
| Tenant isolation by row-level security on every table, fail closed without a tenant | V002 and each migration | `Rule7_*` (`Rule7_EveryTableHasPolicyTest` lists the tables) |
| Rate limits: login, API calls, uploads | `RateLimitFilter` | `RateLimitApiTest` |
| Response headers: CSP `default-src 'self'`, `nosniff`, no referrer, frame ancestors none | `SecurityHeadersFilter` | `SecurityHeadersTest` |
| **Body size**: 2 MB for any request that is not an upload, 413 before it is read (SEC-4) | `BodySizeFilter` | `BodySizeFilterTest`, `RuleSourceImportTest` |
| Every mutating endpoint is audited, by name | `AuditService` | `Rule9_AuditCoverageTest` |
| Quoted text is escaped: the frontend has no `innerHTML`, no `bypassSecurityTrust*`, no `[innerHTML]`; the viewer builds text nodes and one `mark` | `document-viewer.html` | SEC-4 searched `frontend/src` (see the table in `docs/progress/SEC-4.md`) |
| Stored files are served with the type of their file name, never as markup: a fetched or exported HTML page is `text/plain` | `FileType.mediaType`, `DocumentController.file` | `DocumentFileApiTest` |
| CSV exports prefix a formula with `'` | `CsvWriter` | `CsvWriterTest` |

## 1. Academic exports (AC-2, AC-2b, AC-2c)

An export is a folder with `manifest.json` and the files it lists. It reaches Lexvay through a **drop folder** under
`LEXVAY_ACADEMIC_DROP_ROOT`, or an **SFTP** read-only account, and is applied by a job (`SyncAcademicSourceHandler`). Registering
a source is an administrator's action (`POST /academic-sources`, audited); the export itself is written by the institution.

### 1.1 Drop folder

- **Who:** the institution (or anyone with write access to its folder on the server's volume). An administrator of any tenant
  chooses which folder a source reads.
- **Controls:** the manifest and every file, the names of files and folders, links in the folder.
- **Touches:** the files of the drop root, through `DropFolderConnector`; nothing else on the volume.
- **Stops:**
  - A path is relative, has no `..`, `.`, empty segment, backslash, drive letter, control character or character that reorders
    text (`ExportPaths`; `DropFolderConnectorTest`, parametrised).
  - Every segment from the real root to the file is looked at with `NOFOLLOW_LINKS`; a symbolic link anywhere refuses the path
    (`aLinkTo...IsNotFollowed`, `aSymbolicLinkInTheExportIsNotFollowed`).
  - **A file with more than one name (a hard link) is refused** (SEC-4; `aHardLinkToAFileOutsideTheRootIsNotRead`,
    `aHardLinkInTheExportIsNotReadEvenWhenTheHashIsRight`). A hard link is not a symbolic link and looks like a regular file
    inside the root; only its link count shows it.
  - A file is read with a cap of one more byte than allowed, so it is never read whole when too large; each file is at most the
    upload limit (`LEXVAY_UPLOAD_MAX_MB`).
  - **The documents of one export may hold 1 GB together** (SEC-4, `LEXVAY_ACADEMIC_MAX_EXPORT_BYTES`; `AcademicSyncTest`).
  - A document is used only when its SHA-256 equals the manifest's; a manifest names the source it is for, so an export left in
    another folder is not applied to this source (`anExportForAnotherSourceIsRefused`).
  - A name that collides after Unicode normalisation or case folding on a case-insensitive volume names the same file; the
    SHA-256 of each entry still has to match the bytes, so a collision cannot substitute content.
- **Per organisation (SEC-14):** the drop root is shared by every organisation, so each has a folder of its own in it,
  `<root>/<tenant id>/`, which the server names from the tenant the sync runs for and the caller never gives. A source's `dropPath`
  is relative to that folder, so one organisation cannot read the folder of another, learn by a refusal that it exists, or learn
  the id of a source of another (`aSourceCannotReachTheFolderOfAnotherOrganisation...`). An organisation whose folder is missing
  or is a link reads nothing, and the refusal names only its own id. Moving an installation that has folders is in
  docs/OPERATIONS.md ("Move drop folders under their organisation").
- **Directory swapped for a link while a file is read (SEC-14):** Java cannot open a file relative to an open directory, which
  would close this. The path is looked at again after the read: it must still be its own real path (no link on it now) and the
  file must still have the device and inode it had (`aDirectorySwappedForALinkAfterTheCheckIsSeenAfterTheRead`,
  `aFileReplacedByAnotherAfterTheCheckIsSeenAfterTheRead`). A swap that is undone before that look (out, open, back) is not seen.
- **Residual (accepted, Low):** that out-and-back swap needs write access to the folder, which only the institution has, and an
  export that the sync applies anyway; all it adds is reading a file outside the folder that the service can read, and only if
  its SHA-256 equals the one in the manifest, which the writer of the file chooses. Operations: give the drop root its own
  volume, mounted without exec, and give the service account no access beyond it.

### 1.2 SFTP

- **Who:** an administrator registers the source; the server that answers is the institution's.
- **Controls:** the host, port, user and directory (an administrator), and every byte the server sends.
- **Touches:** one outbound connection and the key file named by a `LEXVAY_ACADEMIC_KEY_<NAME>` variable.
- **Stops:**
  - The host key must be the pinned SHA-256 fingerprint; there is no trust on first use and no `known_hosts`. The check runs
    during key exchange, before any credential is offered (`PinnedHostKey`; `SftpSyncTest` refuses another key and shows that
    nothing was sent).
  - The private key is read from the file that the environment variable names. The request can only name a variable that starts
    with `LEXVAY_ACADEMIC_KEY_` (`CreateAcademicSourceRequest`); it never gives a path.
  - Connect, login and idle time are bounded by `LEXVAY_ACADEMIC_SFTP_TIMEOUT`.
  - Only `lstat` and reads are sent; no command is run, no shell, no write. Remote paths are checked like drop paths, and every
    segment is `lstat`ed, a link is refused.
  - File sizes are bounded as for a drop folder, by the `lstat` size and again by the read.
- **Deadline (SEC-14):** a read looks at the job's deadline between 32 KiB pieces, so a pinned server that sends a byte every few
  seconds cannot outlast it; the job runner stops every job at its type's deadline (section 6).
- **Residual (accepted by the owner, D-811):** the address of the host is not checked against internal addresses. A campus SFTP
  server is often on a private network, so private addresses stay allowed, but only for a host that an ADMIN registered with a
  pinned key. An administrator of an organisation could therefore point a source at an address on the server's network. What
  that reveals is whether something answers at that address and port: the connection is refused, times out, or an SSH server
  presents a host key that is not the pinned one (then nothing is sent, and the message names the key it offered). The key
  exchange cannot be completed with anything but the pinned key, so no credential is offered and no file is read. Operations:
  restrict egress of the service at the network to the hosts the pilot uses (docs/OPERATIONS.md, "Set up an SFTP account").
  Rule sources are different: their hosts must resolve to public addresses (section 2).

### 1.3 The manifest

- **Controls:** a JSON document of at most 10 MB, strictly checked against `schemas/academic-export-v1.json`.
- **Stops:**
  - Size 10 MB; the JSON reader's own limits (nesting 500, string length 20 million, name length 50 000) refuse a bomb as "not
    valid JSON" (`aManifestNestedTooDeepIsRefused`).
  - At most 500 programs, 20 000 courses, 20 000 documents, 20 000 withdrawn ids, 5 000 groups of at most 100 courses.
  - No YAML, so no aliases; no archive is accepted; nothing is parsed as XML.
  - A key that suggests student data refuses the whole manifest before the schema is applied (rule 8).
  - **The text patterns of the schema run in linear time** (SEC-4): they once took time quadratic in the length of a string that
    ends in a control character (`aVeryLongNameThatEndsInAControlCharacterIsRefusedAtOnce`).
  - One id names one thing; an id cannot be both listed and withdrawn.
  - Everything is applied through the services a person's actions use, in one transaction, so rules, audit and versions apply.

### 1.4 The files of an export

PDF, DOCX, TXT and HTML, through `DocumentService.store`, the path an upload takes: DOCX inflates to at most 50 MB and 100 times
its size; a PDF has at most 500 pages (checked at upload and when read); a scanned page is rendered at 300 dpi or lower so that
the picture is at most 25 million pixels. See section 4 for the parsers.

## 2. Rule sources (RG-2, RG-3)

A rule source is a URL that Lexvay fetches on a schedule or when asked. An administrator or reviewer registers it
(`POST /rule-sources`, audited) or an administrator imports a registry file (`POST /rule-sources/import`).

- **Who:** administrators and reviewers choose the URL; whoever runs the site chooses the answer, including `robots.txt`.
- **Controls:** the bytes of the answer, its headers, its redirects, how fast it answers, and the DNS records of its host.
- **Touches:** one outbound HTTP request at a time through `JdkHttpFetcher`.
- **Stops:**
  - The scheme is http or https. The host is resolved and **every** address it resolves to must be public: loopback, link-local
    (cloud metadata), private, unique-local, carrier-grade NAT, "this network", multicast, reserved and benchmarking ranges are
    refused (SEC-4 added `192.0.0.0/24`, `198.18.0.0/15`, `240.0.0.0/4`), and so are IPv6 forms that carry an IPv4 address that a
    gateway would connect to (NAT64 `64:ff9b::/96` and `64:ff9b:1::/48`, 6to4 `2002::/16`; `SsrfGuardTest`).
  - Redirects are followed by hand, at most three, and each hop is checked again against the address policy and the source's
    `allowed_hosts` and path prefixes (`everyHopAndTheFinalAddressMustMatchAnAllowedPath`).
  - **A path prefix is compared to the path as the server reads it:** percent-decoded, backslashes as slashes, runs of slashes merged, dot segments
    resolved. `/rules/%2e%2e/admin` and `/rules//../admin` are `/admin`, and `//wp-content/a` is `/wp-content/a` (SEC-4; `FetchScopeTest`,
    and `JdkHttpFetcherTest` for a chain that changes host and then uses a double slash).
  - The body is capped at 20 MB while it is read, and the whole answer at 30 seconds; connecting at 10. No `Accept-Encoding` is
    sent and the client does not decompress, so there is no compression bomb.
  - robots.txt is read and obeyed, per host, at most daily; **only its first 512 KiB are kept and read, and a rule is matched as a
    glob in time proportional to the path** (SEC-4; before it was a regular expression with one `.*` per star, which a hostile
    robots.txt could make exponential: `aRuleWithManyStarsIsMatchedInTimeProportionalToThePath`).
  - A page that is not the rule text (a block or log-in page, a wrong format, a missing identifier) is recorded as suspect and
    moves nothing; a changed text is only a draft that a person approves (rule 1).
  - The profiles read dates and identifiers from text with patterns that cannot run away, and keep at most 50 date hints per page,
    each located with a pass over the stored text (SEC-4; `DateHintsTest`).
- **Import endpoint:** administrator only, audited (`RULE_SOURCES_IMPORTED`), 256 KiB, at most 50 sources, every source checked with
  the rules of the API, always UNREVIEWED so nothing is fetched until a person has read the terms, no host resolved and no check
  queued at import, no `ownerUserId` and no field the caller should not set (the entry has a fixed list of fields).
- **DNS rebinding (SEC-14):** the host is resolved and checked, and the connection goes to the addresses that were checked. While a
  request is in flight its host is pinned to them (`PinnedHosts`), and a resolver the JVM loads at start
  (`PinnedResolverProvider`, `META-INF/services/java.net.spi.InetAddressResolverProvider`) answers the pinned host with them, so a
  name that resolves differently a moment later is not looked up again for this request. The client still connects to the host
  name, so TLS verifies the certificate against it and sends it as SNI and `Host`. Every hop pins its own host
  (`theConnectionGoesToTheCheckedAddressWhateverTheNameResolvesToLater`, `PinnedHostsTest`). The resolver is global to the JVM and
  needs the application's classes on the system class path, as in the image (extracted layers, `java -jar app.jar`); it changes
  nothing for a name that is not pinned. No dependency was added.
- **Fails closed (D-816):** the JVM loads that resolver only from the system class path, and a Spring Boot executable jar run directly
  does not have it there. At start the application resolves a reserved name that only the resolver answers; if it does not, fetching
  is refused ("DNS pinning is not active; run from the extracted layers"), the rule source scheduler does not start, and the health
  report shows `dnsPinning` DOWN. The stack scripts run the extracted jar, as the image does, and the end-to-end run fails unless the
  backend log says pinning is active (`DnsPinningTest`, `JdkHttpFetcherTest.nothingIsFetchedWhereDnsPinningIsNotInForce`,
  `scripts/lib/stack-jar-test.sh`).
- **Residual (Low):** a request that is cancelled after its timeout releases its pin while the client may still be connecting; the
  response is discarded. With a forward proxy configured for the JVM, the proxy resolves the name; do not configure one for the
  service. Prefixes are prefixes: `/rules` also allows `/rules-private`. Write `/rules/` (the registry file does).

## 3. Catalog readings (AC-3)

A person with the ADMIN or REVIEWER role asks for a degree plan or handbook that is already stored to be read
(`POST /programs/{id}/catalog-documents/{documentId}/propose`); the reader proposes facts, each with a quote verified against the
stored page (rule 2); a person accepts or rejects each (`POST /proposals/{id}/decision`, audited, once per proposal).

- **Controls:** the text of the document, which an institution wrote or a contributor uploaded.
- **Touches:** nothing but the database: the reader is deterministic text matching, with no model, no network, no file access.
- **Stops:** the proposal is stored with an exact quote and offsets or dropped (`ProposalVerifier`); numbers come from one parser
  that never adds or rounds (rule 3); a range gives no fact; accepting goes through the services a person's actions use and is a
  409 on any conflict; the tables are append-only with forced RLS. **A cell that cannot be a course row (more than 300
  characters) is not given to the row patterns** (SEC-4): on a cell of blanks or separators they took time quadratic in its length
  (`aHostileCellIsReadInTimeProportionalToItsLength`).
- **Residual:** none known. The other patterns are anchored and bounded; the program statements read whole pages with patterns
  whose repeats are bounded.

## 4. Parsers

| Parser | Input from | Controls |
|---|---|---|
| PDFBox 3.0.8, text and rendering | uploads, exports, fetched files | page count 500 (at upload, again at extraction); OCR pages 200; a page is rendered at 300 dpi or lower, the picture at most 25 million pixels; **a scanned page that declares an image of more than 100 million pixels, on the page or in a form, is not rendered** (SEC-4, `TextExtractorOcrTest`). **Streams (SEC-14):** `lexvay.pdf.max-memory` (256 MB) bounds what PDFBox holds while it reads a PDF, a quarter in memory and the rest in temporary files, and no Flate stream that is not an image may expand to more than a quarter of it, or all of them to more than the whole, counted by inflating each into nothing before PDFBox sees the file (`ContentLimitsTest`). No JavaScript, no external reference, no form is run or fetched. |
| POI 6 (`XWPFDocument`) | uploads, exports, fetched files | inflates to at most 50 MB and 100 times its size, counted while inflating (`ContentLimitsTest`); POI's XML readers do not resolve external entities or DTDs |
| jsoup 1.24 (`HtmlText`) | exports, fetched pages | markup is removed, scripts and styles dropped; no script runs, nothing is fetched, entities are decoded once, nesting is bounded by the parser; the result is plain text served as `text/plain` |
| Jackson 3 JSON | requests, manifests, registry files | request bodies 2 MB (SEC-4); manifest 10 MB, registry 256 KiB; nesting and string length limits of the reader |
| networknt JSON Schema | the manifest | no remote `$ref` (the schema only refers to itself); patterns in linear time (SEC-4) |
| YAML | only seed and evaluation files that an operator provides | not reachable from any endpoint |
| ZIP | read only for DOCX (above); written for the evidence package | the package names its entries with `/`, `\` and control characters replaced, so a document name cannot walk out when it is extracted (`PackageEntries`) |

**What the PDF limit does and does not do (SEC-14, D-812).** PDFBox's own memory setting (`MemoryUsageSetting`, mixed mode) bounds
the copies it makes, and it does not bound how far a stream expands: an object stream of 1.2 MB that expands to 1.2 GB ended in an
out-of-memory error on a 512 MB heap with that setting in force (measured, and it passes with the setting at 1 MB total for a
40 MB stream), because PDFBox decodes object streams, cross-reference streams and fonts into memory whole. The setting is applied as
directed, and the decoded size is bounded by the check before it. **Residual (Medium):** a stream whose first filter is not Flate
(ASCII-85 or hexadecimal first, LZW, run length) is not inflated by the check, so a bomb behind one of those is not stopped; the
fix for that is a parser in a separate process with a memory limit, or a PDFBox release with a decode limit. An out-of-memory
error ends the JVM (`-XX:+ExitOnOutOfMemoryError`).

## 5. Output

Quoted catalog and rule text is escaped wherever it is shown: Angular's interpolation, `white-space: pre-wrap` text nodes, and a
`mark` made by the viewer from offsets. `frontend/src` has no `innerHTML`, no `bypassSecurityTrustHtml`, `Url`, `Script`, `Style`
or `ResourceUrl`, no `DomSanitizer`, no `eval` and no `document.write`. Links to a source (`href` of `rv.sourceUrl`, `s.url`) go
through Angular's URL sanitiser, which turns `javascript:` into `unsafe:`, and open with `rel="noopener noreferrer"`. A file name
may not contain a control character or a character that reorders text (SEC-4), so a name cannot be shown as another.

## 6. Jobs

One thread claims and runs the jobs of every organisation. Every job has a deadline by type (`lexvay.jobs.deadline`, docs/OPERATIONS.md,
"Job deadlines"; 5 to 60 minutes). The runner runs the handler on a worker thread under the job's tenant and waits that long. A job
still running is interrupted and fails for good, once, with the reason on the job, `JOB_FAILED` in the audit trail and `onFailed`
called; the thread is free at once. A handler that ignores the interrupt cannot commit late: the deadline is checked inside its
transaction before it ends (`whatAHandlerThatIgnoresTheInterruptDoesAfterTheDeadlineIsNotCommitted`). The SFTP read looks at the
deadline between pieces. **Residual (Low):** a handler stuck in a call that cannot be interrupted (a JDBC statement, a native
call) keeps its worker thread and its database connection until the call returns; deadlines that fire are visible as failed jobs.
