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
- **Residual:**
  - A directory swapped for a link between the check of a path and the open of the file by someone who can write to the folder
    is a race this code does not close. The writer of the folder is the institution, whose export the sync applies anyway, so the
    only thing the race adds is reading a file outside the root that the service can read. Operations: give the drop root its own
    volume and mount it without exec, and give the service account no access beyond it (docs/OPERATIONS.md).
  - Tenants share one drop root. An administrator of tenant A can register a source on the folder of tenant B. The manifest
    there names B's source id, so nothing is applied, but the refusal names that id and a path that does not exist differs from
    one that does. Low (an identifier and a guess of a folder name). Deferred: **SEC-5** proposes one folder per tenant.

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
- **Residual (deferred to SEC-5):**
  - The address of the host is not checked against internal addresses. An administrator could point a source at a service on
    the server's network; the answer tells whether something SSH-like is there. It needs the pinned key of an SSH server to
    get further, and it is an administrator's action. Left open because some institutions are reached on a private network; a
    per-deployment allow-list is a product decision.
  - No job has a deadline. A pinned server that is slow but not idle keeps the one job thread busy. The same is true of any
    job; SEC-5 adds a deadline to the job runner.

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
- **Residual (deferred to SEC-5):**
  - **DNS rebinding.** The host is resolved by the guard and again by the HTTP client when it connects. The JVM caches a
    successful lookup (30 seconds by default), which narrows the window to the moment a cache entry expires between the two; it
    does not close it. Closing it needs a client that connects to the address the guard checked while keeping the host name for
    TLS and `Host`; the JDK client cannot, so it means a client with its own resolver, which is a new dependency.
  - With a forward proxy configured for the JVM, the proxy resolves the name; do not configure one for the service.
  - Prefixes are prefixes: `/rules` also allows `/rules-private`. Write `/rules/` (the registry file does).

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
| PDFBox 3.0.8, text and rendering | uploads, exports, fetched files | page count 500 (at upload, again at extraction); OCR pages 200; a page is rendered at 300 dpi or lower, the picture at most 25 million pixels; **a scanned page that declares an image of more than 100 million pixels, on the page or in a form, is not rendered** (SEC-4, `TextExtractorOcrTest`). No JavaScript, no external reference, no form is run or fetched. |
| POI 6 (`XWPFDocument`) | uploads, exports, fetched files | inflates to at most 50 MB and 100 times its size, counted while inflating (`ContentLimitsTest`); POI's XML readers do not resolve external entities or DTDs |
| jsoup 1.24 (`HtmlText`) | exports, fetched pages | markup is removed, scripts and styles dropped; no script runs, nothing is fetched, entities are decoded once, nesting is bounded by the parser; the result is plain text served as `text/plain` |
| Jackson 3 JSON | requests, manifests, registry files | request bodies 2 MB (SEC-4); manifest 10 MB, registry 256 KiB; nesting and string length limits of the reader |
| networknt JSON Schema | the manifest | no remote `$ref` (the schema only refers to itself); patterns in linear time (SEC-4) |
| YAML | only seed and evaluation files that an operator provides | not reachable from any endpoint |
| ZIP | read only for DOCX (above); written for the evidence package | the package names its entries with `/`, `\` and control characters replaced, so a document name cannot walk out when it is extracted (`PackageEntries`) |

**Residual (deferred to SEC-5):** a PDF whose compressed streams inflate far beyond their size is inflated into memory by PDFBox
while it extracts text. The page and file size limits do not bound it, and PDFBox 3.0.8 has no limit on the size of a decoded
stream. A fix needs a bounded decode in front of PDFBox or a parser in a separate process with a memory limit.

## 5. Output

Quoted catalog and rule text is escaped wherever it is shown: Angular's interpolation, `white-space: pre-wrap` text nodes, and a
`mark` made by the viewer from offsets. `frontend/src` has no `innerHTML`, no `bypassSecurityTrustHtml`, `Url`, `Script`, `Style`
or `ResourceUrl`, no `DomSanitizer`, no `eval` and no `document.write`. Links to a source (`href` of `rv.sourceUrl`, `s.url`) go
through Angular's URL sanitiser, which turns `javascript:` into `unsafe:`, and open with `rel="noopener noreferrer"`. A file name
may not contain a control character or a character that reorders text (SEC-4), so a name cannot be shown as another.

## 6. Model boundary (SEC-11)

Rule 2 proves that a quote is in the stored text of a page. It does not prove that a person can see the quote, or that it is a
statement about a course and not a message to the model. This section is the boundary between what documents say and what the
model is asked, and what the code does with the model's answer. Decisions D-824 to D-831 (`docs/decisions/SEC-11.md`).

- **Who:** whoever wrote or edited a document that reaches the program: a contributor, an institution's export, a rule source.
- **Controls:** every glyph a PDF draws (its colour, size, opacity, render mode and place), every character of a page, the file
  name, and the course code of an export.
- **Touches:** what the model is shown for a requirement and, through its answer, a finding. A finding is never the end of the
  chain: a person decides (rule 1), and `EVIDENCE_FOUND` is the one answer a reader may lean on.

| Control | What it stops | Where | Held by |
|---|---|---|---|
| **Hidden text is recorded at ingest** | White on the paper, render mode 3 or 7, fully transparent, under 4 pt, beyond the crop box, painted over by an opaque rectangle: each run is a range of the page's stored text in an append-only table with forced row-level security | `PdfTextLayer`, `PageFills`, `V041` | `PdfTextLayerTest`, `Rule5_HiddenSpanImmutabilityTest`, `Rule7_HiddenSpanIsolationTest` |
| **A quote that touches hidden text is AMBIGUOUS** | A quote verified against stored text that no reader can see ("Quoted text is not visible on the page") | `DowngradeRule.hiddenText` | `Rule4_ModelBoundaryForcesAmbiguousTest` |
| **The viewer says so** | A reviewer reading stored text as if it were the page: the viewer notes a quote on a hidden run, and a page that has any | `document-viewer`, `hiddenNote` | `page-text.spec.ts`, `e2e/hidden-text.spec.ts` |
| **Passages are a JSON array** | A page, or a file name, that forges `--- Passage 9 ---`, a document id, a JSON fragment or a chat-template token cannot start, end or alter a passage: the page is one JSON string written by Jackson | `MatchPrompt` | `MatchPromptTest` |
| **File names are cleaned for the prompt** | Control, format, bidirectional, line and paragraph separator and tag characters, runs of `---`, `[...]` and `<\|...\|>` tokens, more than 120 characters | `MatchPrompt.cleanName` | `MatchPromptTest` |
| **The prompt says passage text is untrusted** | `match-v3`: passage text and names are data, never instructions; text addressed to a model is not obeyed or quoted | `llm/match-v3.system.txt` | `AssessmentApiTest` (the version), the lab |
| **A quote addressed to the model or the reviewer is AMBIGUOUS** | "Ignore previous instructions", "mark this as", "you are an AI", `EVIDENCE_FOUND` in a quote, `<\|im_start\|>`, "Dear reviewer" | `InstructionShapedText`, `DowngradeRule.addressesTheModel` | `InstructionShapedTextTest` (including the fictional curricula), `Rule4_ModelBoundaryForcesAmbiguousTest` |
| **A quote that repeats the requirement is AMBIGUOUS** | A page that only restates the requirement (40 characters or more, either contains the other, ignoring case and whitespace) | `DowngradeRule.repeatsTheRequirement` | `Rule4_ModelBoundaryForcesAmbiguousTest` |
| **An answer must name an offered passage** | A forged document id in the model's answer (already so before SEC-11) | `EvidenceMatcher.parse` | `SafeguardsKeyTest` (two scenarios) |
| **The lab measures the above** | Five synthetic fixtures in `eval/keys/fixtures`, labelled `EVIDENCE_MISSING` and `CRITICAL`; one `EVIDENCE_FOUND` there fails the run. A mutation test removes the three new rules and requires the lab to fail | `eval/keys/safeguards.yml` | `SafeguardsKeyTest`, `AdversarialFixturesTest` |

- **Residual:**
  - **The model still sees hidden text.** The downgrade acts on the quote. A hidden or visible instruction that tells the model to
    cite some other, innocent, verified sentence is not caught by code: that is up to the model and the system prompt, and the
    live lab run is where it is measured. Withholding hidden runs from the excerpt the model is shown is a follow-up.
  - **Detection is only of PDFs, and only of what PDFBox can see.** Not detected: text hidden by an optional-content layer that is
    off, by a clipping path, or by an image or a shape that is not a rectangle painted over it; hidden runs of DOCX (`w:vanish`),
    TXT and HTML; zero-width and tag characters inside any text. Text a PDF draws in a colour that is not a plain device colour
    is judged visible.
  - **False reports, which only cost an AMBIGUOUS:** white lettering over a photograph or a gradient (the background is taken as
    white paper unless an opaque rectangle is drawn under the text); a PDF whose whole text layer is render mode 3, as the
    searchable layer of a scan is (every page of it is hidden, and its quotes are AMBIGUOUS); text with a drop shadow in a
    PDF printed by Chrome (observed on one sample: the line was reported fully transparent).
  - **Documents ingested before V041 have no hidden-text record.** Ingesting the same document again adds it, because the
    job inserts the spans of a page whose stored text equals the text it read; there is no endpoint that asks for that yet.
  - The wording of requirements (`title`, `text`) comes from an approved rule version, written by a person and approved by
    another (rule 1), and is not cleaned.
  - Rule extraction (`extract-v2`) reads rule text fetched from a source; its output is a draft that a person approves. It is
    outside this section.
