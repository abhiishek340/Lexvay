### SEC-4 — Security pass over the real-data surfaces (D-708 to D-715)

Context: RG-2, RG-3, AC-2, AC-2b, AC-2c and AC-3 added ways for outside bytes to enter Lexvay (drop folders and SFTP, export
manifests and their files, fetched rule pages, catalog text, a registry import). This item threat-models each one in
`docs/SECURITY.md`, attacks it with hostile input, and fixes what it finds, each with a test that fails without the fix. It adds no
feature. Evidence class: unit and integration tests on this machine, loopback only; no host was contacted, no paid service used.
No dependency was added (nothing to record in D-002) and the only migration question was answered "none needed".

**D-708 — The threat model is `docs/SECURITY.md`, organised by entry point, and every limit has one home.** Each entry point lists who
reaches it, what the attacker controls, what it touches, the control, and what remains. A limit is configured where its class of
input is: `ContentLimits` for what a parser may be given (now also the pixels of a scanned page), `AcademicProperties` for the
sum of an export, `RequestLimitProperties` for the body of a request, and the manifest schema for the shape of a manifest. Each is
refused with a 4xx or a recorded sync failure; none ends in an out-of-memory error.

**D-709 — The schema's text patterns run in linear time.** `externalId`, `exportId`, `text` and `catalogYear` accepted "no control
character, and one character that is not white space" with `^[^c]*[^\sc][^c]*$`, whose two outer loops overlap: on a string of
n characters that ended in a control character the engine tried every split, in time n². 40 000 characters took 7 seconds, and
the manifest may be 10 MB, so one string could hold a job thread for hours. The pattern is now `^(?=[^c]*[^\sc])[^c]+$`: a
lookahead for the one non-blank character and a single loop for the rest, the same set of strings. A 5 million character string
takes 60 ms. The test refuses a 60 000 character name within 3 seconds.

**D-710 — A path prefix and the address policy judge what the server will do, not what the URL says.** `FetchScope.path` took the
raw path, resolved dot segments, then decoded: `/rules/%2e%2e/admin` is allowed by the prefix `/rules/` because the dots are not
dots until decoded, and servers decode them before they resolve the path. It now decodes first (and reads a backslash as a slash and a run of slashes as one, because servers merge them before they
resolve dot segments: a site was seen to redirect to `commerce.utah.gov//wp-content`, and `/dopl//../admin` is `/admin`),
then resolves dot segments by hand: `new URI(null, null, path, null)` was tried and rejected, because a path that starts with
`//` is read as an authority. `SsrfGuard` also refuses `192.0.0.0/24` (the IETF block, where an old cloud metadata address lives),
`198.18.0.0/15`, `240.0.0.0/4` (including the broadcast address), and the IPv6 forms that carry an IPv4 address a gateway connects
to: NAT64 `64:ff9b::/96` and `64:ff9b:1::/48`, and 6to4 `2002::/16`. The TEST-NET blocks stay allowed: the tests use them as public
addresses and they are not routable, so they reach nothing.

**D-711 — robots.txt rules are matched as globs, and only the readable part is kept.** `RobotsRules` built a regular expression
with `.*` for every star: `Disallow: /*e*e*e...*z` with 40 stars on a path of 300 `e` is exponential, and the file is written by
the host being fetched. A rule is now its pieces between stars, matched left to right with `startsWith`, `indexOf` and a suffix
test: the same answers (the new tests compare the grammar case by case) in time proportional to the path times the number of
stars. The body was stored whole (up to the 20 MB fetch cap) although only 512 KiB were read; `RobotsRules.bounded` is applied once,
where it is stored.

**D-712 — A row of a catalog is a short cell, and a page states few dates.** `CatalogReader.row` passed the whole text of a cell to
patterns with a lazy `.*?` before a run of white space and separators; a cell of 80 000 blanks held a thread for more than the
test's 3 seconds. A title is at most 200 characters and its credits a few more, so a cell of more than `MAX_TITLE + 100` is not a
row and is not given to those patterns. `DateHints` located each hint with a pass over the whole stored text, once per match,
including repeats and dates that do not exist: a page of 50 000 lines "Effective 7/1/2099" was 50 000 passes over a megabyte. It
now skips a date that does not exist and a quote it has already looked up, and stops at 50 hints (`MAX_HINTS`); no real page states
more than a handful.

**D-713 — A drop folder is read file by file, with one name each, within a budget.** A hard link is no symbolic link: a file that
the institution or anyone with write access to the folder links to a file outside the root is a regular file inside it, and
`NOFOLLOW_LINKS` does not see it. The link count (`unix:nlink`) does, so a file with more than one name is refused. The server runs
on Linux or macOS, where the count is known. A name may not hold a control character of either range or a character that reorders
text (U+061C, U+200E and U+200F, U+202A to U+202E, U+2066 to U+2069), in a path (`ExportPaths`) or a document's name
(`DocumentService.requireUsableFile`): `report-fdp.exe` cannot be shown as `report-exe.pdf`. Each file of an export was bounded by
the upload limit and the manifest lists at most 20 000, so an export could bring in 500 GB in one transaction;
`lexvay.academic.max-export-bytes` (default 1 GB) bounds the sum, and an export over it is refused whole before the file that would
pass it is stored. Documents already brought in by an earlier export do not count.

**D-714 — Every request body that is not an upload is bounded, in one filter.** `@RequestBody byte[]` and every JSON body were read
whole, however large, so an administrator's registry import checked 256 KiB after reading the file. `BodySizeFilter` (right behind
the headers filter) answers a body that announces more than `lexvay.request.max-body-size` (default 2 MB) with 413 and a problem
detail before anything reads it, and cuts a chunked body off when it passes the limit, so the read fails and the request is
answered as unreadable (400). Multipart requests are left to `spring.servlet.multipart`, which has its own limit and its own 413.
Nothing in the product sends a body of more than a few hundred kilobytes (the largest is a requirement list).

**D-715 — A scanned page is not rendered when it declares an image too large to decode, and what cannot be fixed here is deferred
by name.** The renderer allocates the declared size of an image before it reads a pixel, so a PDF of a few hundred bytes that says
"one image of 12 000 by 12 000" costs hundreds of megabytes, and "100 000 by 100 000" the heap. `ContentLimits.requirePdfImagePixels`
reads only the declared sizes of the images on the page and in the forms it draws (each form once) and refuses the document with a
`ContentLimitException` above 100 million pixels (a 600 dpi scan of a letter page is 34 million); it runs before the page is
rendered, only for a page that would go to the OCR engine. Findings that need a design and are not patched halfway are written up
in `docs/progress/SEC-4.md` for the orchestrator to schedule as **SEC-5**: connecting to the address the guard checked (DNS
rebinding), a deadline for every job, a drop folder per tenant, a policy for the addresses of SFTP hosts, and a bounded decode of
PDF streams. None of them can be reached by a person without an administrator's or an institution's cooperation, and each is
described in `docs/SECURITY.md` with what limits it today.
