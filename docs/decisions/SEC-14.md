### SEC-14 — The surfaces SEC-4 deferred (D-808 to D-816)

Context: SEC-4 fixed twelve findings and wrote six more up as deferred (`docs/progress/SEC-4.md`). The owner decided each; this item
does them. Evidence class: unit and integration tests on this machine, loopback only, one container run for Linux behaviour; no
paid service, no host contacted. No dependency was added (nothing to record in D-002) and no migration was needed.

**D-808 — A fetch connects to the addresses the guard checked, through a resolver the JVM loads, and TLS is untouched.**
`UrlPolicy.allowedAddresses` returns what the guard resolved and judged; `JdkHttpFetcher` pins the host of each hop to those
addresses for the length of the request (`PinnedHosts.pin`, closed with the request), and `PinnedResolverProvider`, a
`java.net.spi.InetAddressResolverProvider` registered in `META-INF/services`, answers a pinned host with them and every other name
and every reverse lookup with the JVM's own resolver. The options looked at: connecting by IP with a `Host` header needs the JVM-wide
property `jdk.httpclient.allowRestrictedHeaders` and loses SNI and certificate checking against the name (the endpoint
identification of the JDK client uses the URI's host, which would be the IP); a hand-made HTTP client over a socket is a second
HTTP parser; a client library with a per-request resolver is a new dependency. The resolver SPI keeps the URL, so the host name is what
TLS verifies, what is sent as SNI and as `Host`. It needs the application's classes on the system class path: the image runs
`java -jar app.jar` over extracted layers (Dockerfile), where it is, and so does Maven's test runner; a Spring Boot fat jar
run directly would not load it, and the rebinding test would fail there, so that is how the claim is held. The JVM caches lookups for
30 seconds, so the pin matters when the entry expires between the guard's lookup and the connect, which is the window the attack
needs; the pin answers on that miss. Pins are counted per request and merged for one host, so two requests at once do not undo each
other.

**D-809 — Every job has a deadline, and the runner stops waiting for it.** `JobRunner` runs the handler on a daemon worker thread of
its own, under the job's tenant and log context, and waits `lexvay.jobs.deadline.by-type.<TYPE>` (`fallback` 30 minutes; shipped:
check a rule source 5, propose facts 10, report 15, extract requirements 20, ingest, sync and package 30, assessment and rerun 60).
At the deadline the worker is interrupted and abandoned, and the job fails for good (a `PermanentJobFailure`: running it again takes
as long), with the reason on the job, `JOB_FAILED` audited and `onFailed` called, so the record is marked failed and the runner takes
the next job. A handler that does not look at its interrupt cannot commit late: `JobDeadline.check()` runs inside the transaction
after the handler returns, so a handler that came back after the deadline rolls back. The window between that check and the commit is
microseconds. What it cannot do is free a thread stuck in a call that cannot be interrupted; that thread and its connection end with
the call, and the job is already failed.

**D-810 — One folder per organisation under the drop root.** `DropFolderConnector` reads `<root>/<tenant id>/<dropPath>`; the tenant
is the one the sync job runs under (`TenantContext.require()`), never a field of the request, and the folder is checked like any
path (a directory, not a link). `dropPath` is relative to it, so another organisation's folder cannot be named, and a refusal names
only the caller's own id. There is no fallback to the old layout: a fallback is the hole. No migration of the database is needed;
OPERATIONS has the steps to move existing folders, and the evaluation lab and the end-to-end suite create theirs under the tenant
folder.

**D-811 — SFTP hosts on private networks stay allowed, for hosts an administrator registered with a pinned key (the owner's
decision).** Campuses reach their servers on private addresses, so the SFTP host is not checked against internal ranges. The control
is that only an ADMIN registers a source, the host key must be the pinned one (checked before any credential is offered), the key
file is chosen by the operator's variable name, and nothing but reads is sent. The risk accepted is in `docs/SECURITY.md` section 1.2:
an administrator can learn whether a service answers at an internal address and port, and nothing more; the network's egress rules are
the control for the rest. No code changed.

**D-812 — The PDF limit that works is the decoded size; PDFBox's memory setting is applied and measured.** The direction was
`MemoryUsageSetting` in mixed mode from one setting, so that a PDF over it fails ingestion. It is applied
(`ContentLimits.pdfStreamCache`, `lexvay.pdf.max-memory`, a quarter in memory and all of it in total, for ingest and at upload) and it
bounds what PDFBox writes to its scratch cache. It does not bound a decoded stream: a crafted PDF with an object stream of 1.2 MB that
expands to 1.2 GB ended in `OutOfMemoryError` on a 512 MB heap with the setting in force, and a 40 MB one loaded with the total at 1 MB,
because PDFBox decodes object streams, cross-reference streams and fonts into byte arrays. An out-of-memory error ends the JVM
(`-XX:+ExitOnOutOfMemoryError`), which is not a clean failure. So the same setting also drives `ContentLimits.requireBoundedPdfStreams`,
which inflates every Flate stream that is not an image into nothing, counting, before PDFBox sees the file: a quarter of the setting
for one stream, the whole for all, refused as a `ContentLimitException` (400 at upload, a permanent failure at ingest, recorded). It does
not cover a stream whose first filter is not Flate; that and an engine-level answer (a separate process with a memory limit, or a PDFBox
with a decode limit) are the remaining risk, in SECURITY.md. This is a different design from the one asked for, reported here and in the
pull request for the orchestrator to accept or replace.

**D-813 — A drop path is looked at again after the read; the out-and-back swap is accepted.** Java cannot open a file relative to an open
directory. After the bytes are read, `DropFolderConnector.requireUnchanged` checks that the path is still its own real path (so no link
is on it now) and that the file has the device and inode it had; a swapped directory or replaced file is refused. A swap that is undone
before the look is not seen, needs write access to the folder (the institution's) and a file whose SHA-256 the manifest names; accepted
as Low in SECURITY.md.

**D-814 — Long loops look at the deadline.** `JobDeadline.check()` is called between pieces of an SFTP read and before a handler's
transaction ends. Other handlers do their work in the database and in single calls that the interrupt reaches; a handler that adds a
long loop calls it too. A thread that is not running a job has no deadline.

**D-815 — What is left.** The SEC-4 list is closed except for: a PDF stream whose first filter is not Flate, and a bomb that needs an
engine-level limit (D-812); a job stuck in a call that cannot be interrupted keeps its thread and connection until it returns (D-809);
and an out-and-back swap of a directory in a drop folder (D-813). Each is in `docs/SECURITY.md` with its severity.

**D-816 — A control that cannot be loaded must not fail open silently: the pinning is probed at start, and fetching is refused without it.**
The resolver of D-808 is loaded by the JVM only when the application's classes are on the system class path: the extracted jar (the
image), Maven and the tests have it, and a Spring Boot executable jar run directly does not (its classes live under `BOOT-INF` in a
nested loader). Every way of running the application in this repository that used `java -jar` on the executable jar (the
end-to-end, evaluation and smoke stacks) had the pinning silently off. The checks looked at: reading `java.net.spi` configuration
(the JVM does not say which provider it chose); checking the class loader of the application (it says nothing of the JVM's
resolver); and asking the resolver. The last is the only one that tests the thing itself: `PinnedResolverProvider` answers one
reserved name that no DNS knows (`dns-pinning-probe.lexvay.invalid`, address 192.0.2.1) and `DnsPinning` resolves it once when
the application starts. If the answer is not the provider's, then `JdkHttpFetcher.fetch` refuses before it does anything, with
"DNS pinning is not active; run from the extracted layers (java -Djarmode=tools -jar app.jar extract, then java -jar the extracted
app.jar)", which a check of a rule source records as its reason; `RuleSourceScheduler` does not start when monitoring is enabled;
and the full health report on the management port shows `dnsPinning` DOWN with that reason. It is not in the readiness group: the
application still serves people, and only fetching is refused. The application logs `DNS pinning is active` (INFO) or the error.
Every stack script now runs the backend the way the image does: `stack_package_backend` extracts the packaged jar with
`java -Djarmode=tools -jar ... extract --destination backend/target/extracted-<stack>-<slot> --application-filename app.jar` and runs
that `app.jar`, and `scripts/e2e.sh` fails the run unless the backend log says pinning is active. `make dev`, `make seed` and
the tests run through Maven's class path, which has it. `scripts/lib/stack-jar-test.sh` (`make test-scripts`) holds the scripts to
this.
