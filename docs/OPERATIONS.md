# Operations

How to build, run, configure and observe Lexvay in production form. Decisions behind this page are in
`DECISIONS.md (D-140 to D-149)` (D-140 to D-149).

## Build

```
make image          # docker build -t lexvay:local .
```

One image serves the API and the Angular app. The `Dockerfile` has three stages: Node builds the bundle, the JDK
builds the jar with the bundle inside and splits it into layers, the JRE runs it. Nothing from the first two stages
(source, tests, Maven and npm caches) reaches the runtime image; `make smoke` checks that.

The PrimeNG license key is a **build-time** argument: `LEXVAY_PRIMEUI_LICENSE=<key> make image` (or in `.env` for
`docker compose build`). It is passed to `ng build --define` and compiled into the bundle the browser downloads; it is
not read at runtime and not stored in any image layer other than that bundle (the Node stage is discarded). Do not
push an image built with a real key to a public registry. Without it the app builds and runs and shows a license notice.

### Continuous integration

Job `image` in `.github/workflows/ci.yml` runs after `test` succeeds, on every pull request and every push to `main`
(D-240 to D-244). It builds this `Dockerfile` with Buildx and the GitHub Actions cache (`type=gha`, `mode=max`),
loads the result into the runner's Docker as **`lexvay:ci-<full commit sha>`** (never pushed anywhere, no license key),
writes the image size to the job summary, then runs `scripts/smoke.sh lexvay:ci-<sha>` on slot 0. Any failed smoke
check fails the job and the log shows the last 40 lines of the container's output. To repeat it on a machine:
`docker build -t lexvay:ci-local . && scripts/smoke.sh lexvay:ci-local` (`scripts/smoke.sh` alone builds
`lexvay:local`, which is what `make smoke` does). The script uses the Docker daemon the CLI already points at
(`DOCKER_HOST` when set).

### Pinned base images (checked 2026-11-26)

| Stage | Tag | Digest |
|---|---|---|
| web | `node:26.13.1-bookworm-slim` | `sha256:0042e17d232a87a2cd485be1da7900fca4d10a4ad11b29e9285da1d2e54798c9` |
| build | `eclipse-temurin:21.0.13_9-jdk-noble` | `sha256:bc12ebd88ffa6dda0092940e179365b05aef8d813b867f9df5a1f168c9a44feb` |
| runtime | `eclipse-temurin:21.0.13_9-jre-noble` | `sha256:b4f9d2a0bc273417cf5219b7b832bbf0493ed500b7b57d5001d9f83374659060` |

The tags are what the Dockerfile uses; the digests identify the images that were pulled and tested. To pin by
digest, write `FROM image:tag@sha256:...`. Maven comes from the wrapper (3.10.2, D-002); Spring Boot 4.1.3.

### Size and cold start (measured on this machine, Apple silicon, Colima)

| Measure | Value |
|---|---|
| Image, compressed content | 227 MB (`docker image ls`, CONTENT SIZE) |
| Image, unpacked on disk | 718 MB (`docker image ls`, DISK USAGE); the JRE base is 159 MB of JVM plus Ubuntu, the application layer 126 MB of libraries and 0.6 MB of application code |
| `Started LexvayApplication in` | 1.8 s, 3.0 s and 4.1 s in three runs (JVM start to ready, with Flyway validating 7 migrations) |
| `docker compose up --wait app` to healthy | 5 to 6 s (compose polls the health check, so this is an upper bound) |

These were measured with the other agents' builds running on the same machine; treat them as order of magnitude.

## Run

```
cp .env.example .env                       # development defaults; no secrets are committed
docker compose --profile app up --build    # PostgreSQL 18.7 and the app
```

The app is on `http://localhost:8080` (`LEXVAY_APP_PORT`) and its management port on
`http://127.0.0.1:8090` (`LEXVAY_APP_MANAGEMENT_PORT`, bound to loopback). Without `--profile app` compose starts only
the database, as before. The `migrate` service runs first and exits: it applies the migrations as the schema owner, and
only it holds the owner's password (see "Database roles and migrations"). To load the fictional demo tenants into that
database with the same image:

```
docker compose --profile app run --rm --no-deps migrate
docker compose --profile app run --rm --no-deps -v "$PWD/seed:/seed:ro" \
  -e SPRING_PROFILES_ACTIVE=seed -e LEXVAY_SEED_DIR=/seed app
```

`make smoke` does all of the above in an isolated compose project (`LEXVAY_E2E_SLOT` shifts the ports: database
5433+slot, app 8081+slot, management 9091+slot) and then proves: non-root user, read-only root filesystem, no source
or caches in the image, the app shell on `/` and on a deep link with the right cache headers, sign-in through the
container, an API read, a 404 problem detail with the request id, the usage endpoint, the scrape, ECS logs, and a
graceful stop.

The container runs as uid 10001 with a read-only root filesystem. Everything it writes is under `/var/lexvay`
(uploaded files in `files/`, temporary files in `tmp/`); mount a volume there. In a cluster, run with
`readOnlyRootFilesystem: true` and an `emptyDir` or volume at that path.

## Configure

All configuration is `LEXVAY_*` environment variables; `.env.example` lists every one with its default.

| Variable | Meaning | Default |
|---|---|---|
| `LEXVAY_PORT` | Main port (app, API, `/livez`, `/readyz`) | 8080 |
| `LEXVAY_MANAGEMENT_PORT` | Management port (`/actuator/prometheus`, `/actuator/health`). Keep it off the public network. `-1` turns it off | 8090 |
| `LEXVAY_SHUTDOWN_GRACE` | Time a stop waits for open requests and the running job | 30s |
| `LEXVAY_DB_URL`, `LEXVAY_DB_APP_*` | PostgreSQL URL and the application role the service connects as (D-013, D-034) | see `.env.example` |
| `LEXVAY_DB_OWNER_*` | The schema owner role. Read only by the migration step (`java -jar app.jar migrate`), never by the service (SEC-5, D-792) | see `.env.example` |
| `LEXVAY_LLM_PROVIDER`, `LEXVAY_LLM_MODEL`, `LEXVAY_LLM_EFFORT`, `ANTHROPIC_API_KEY` | Model (D-033). `fake` is for demos only; `anthropic` is billed; `openai-compatible` is a server you run (see "Local inference"). The model is empty for `anthropic` (it then uses its default) and required for `openai-compatible` | `fake` |
| `LEXVAY_LLM_BASE_URL`, `LEXVAY_LLM_API_KEY`, `LEXVAY_LLM_TIMEOUT_SECONDS`, `LEXVAY_LLM_ALLOWED_HOSTS`, `LEXVAY_LLM_SEED` | The `openai-compatible` provider (EV-1, D-616): the server's base URL (required), an optional bearer token, the seconds a call may take, the hosts the base URL may name, and an optional integer sent as `seed` | empty, empty, `120`, `localhost,127.0.0.1,::1`, empty |
| `LEXVAY_LLM_PAID_APPROVED`, `LEXVAY_LLM_MONTHLY_BUDGET_USD`, `LEXVAY_LLM_RATES` | The spend gate for a metered provider and the one price table (see "Data mode and the spend gate"). `LEXVAY_LLM_RATES` replaces `LEXVAY_LLM_PRICE_INPUT_PER_MTOK` and `LEXVAY_LLM_PRICE_OUTPUT_PER_MTOK`, which are no longer read | `false`, `0`, empty |
| `LEXVAY_FILESTORE`, `LEXVAY_FILESTORE_PATH`, `LEXVAY_S3_BUCKET` | Where documents are stored | image: `/var/lexvay/files` |
| `SPRING_PROFILES_ACTIVE` (compose: `LEXVAY_PROFILES`) | The image sets `prod` (structured logs); use `prod,oidc` for single sign-on, because setting only `oidc` drops the production log format | `prod` |
| `LEXVAY_OIDC_ISSUER_URI`, `LEXVAY_OIDC_CLIENT_ID`, `LEXVAY_OIDC_CLIENT_SECRET`, `LEXVAY_OIDC_POST_LOGIN_URL` | Single sign-on (WS-SEC, D-090) | empty |
| `LEXVAY_COOKIE_SECURE` | `true` when users reach the service over HTTPS | false |
| `LEXVAY_FORWARD_HEADERS` | `native` behind a reverse proxy or load balancer, so client address and scheme come from the proxy headers; leave `none` when the container is reached directly | none |
| `LEXVAY_RATELIMIT_LOGIN_PER_MINUTE`, `LEXVAY_RATELIMIT_API_PER_MINUTE`, `LEXVAY_RATELIMIT_UPLOAD_PER_MINUTE`, `LEXVAY_UPLOAD_MAX_MB` | Rate limits and upload size (WS-SEC) | 10, 600, 30, 25 |
| `LEXVAY_PDF_MAX_MEMORY` | What PDFBox may hold while it reads a PDF (a quarter in memory, the rest in temporary files), and, as a quarter of it, how far one compressed stream of a PDF may expand; a PDF over either is refused (SEC-14) | `256MB` |
| `LEXVAY_REQUEST_MAX_BODY_SIZE` | The largest body of a request that is not an upload (SEC-4); a larger one is answered with 413 before it is read | `2MB` |
| `LEXVAY_PACKAGE_MAX_BYTES` | Largest evidence package, in bytes; a larger one fails its job with a message and nothing is stored (F15) | 536870912 (512 MB) |
| `LEXVAY_RULE_SOURCES_ENABLED`, `LEXVAY_RULE_SOURCES_POLL_INTERVAL_MS` | Whether the service queues checks of permitted rule sources on a schedule, and how often it looks for due ones (F12). Off by default. See "Monitoring etiquette" | `false`, 300000 |
| `LEXVAY_MONITOR_CONTACT_URL` | An http(s) page where a board's webmaster can reach whoever runs this service. It is part of every request's User-Agent, and without it nothing is fetched (RG-2, D-566) | empty |
| `LEXVAY_SOURCE_MIN_HOST_INTERVAL_SECONDS` | The least time between two requests to one host, across all instances and tenants (RG-2, D-569) | 30 |
| `LEXVAY_PASSWORD_HASH_CONCURRENCY` | How many password hashes (sign-in, choosing a password) may run at once, 32 MiB of heap each; a caller that waits 2 seconds gets 503 with `Retry-After: 2` (D-407) | processors, at least 2 |
| `LEXVAY_RULE_EXPIRY_ENABLED`, `LEXVAY_RULE_EXPIRY_CRON` | The nightly check for rules no longer in force (LAW-7, D-819; see "Rules that stop being in force"): whether the scheduler queues it, and when (Spring's six-field cron, in UTC) | `true`, `0 30 0 * * *` |
| `LEXVAY_ACADEMIC_ENABLED`, `LEXVAY_ACADEMIC_POLL_INTERVAL_MS`, `LEXVAY_ACADEMIC_DROP_ROOT`, `LEXVAY_ACADEMIC_SFTP_TIMEOUT`, `LEXVAY_ACADEMIC_MAX_EXPORT_BYTES`, `LEXVAY_ACADEMIC_KEY_<NAME>` | Academic exports (AC-2, D-596 to D-605; see "Academic exports"): whether the scheduler queues due syncs, how often it looks, the folder under which drop folders live (empty: none can be added), the connect, login and idle time of an SFTP account, how many bytes of documents one export may bring in (SEC-4; larger is refused, nothing applied), and one variable per SFTP private key whose value is the path of the key file | `false`, `60000`, empty, `30s`, `1GB`, none |
| `LEXVAY_AUDIT_SEAL_INTERVAL_MS` | How often the sealer chains new audit entries into the tamper-evident trail (SEC-3, D-533); an entry is sealed within about this time of being written | 2000 |

OCR of scanned PDFs (`LEXVAY_OCR`) checkpoints every page in its own committed transaction (`document_ocr_page`, FIX-6), so a retried ingest resumes after the last page that was read instead of recognising the whole document again.

The JVM options are in `JAVA_OPTS` (default `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -XX:-UsePerfData
-Djava.io.tmpdir=/var/lexvay/tmp`); override the variable to change them. Password hashing needs heap headroom of
`LEXVAY_PASSWORD_HASH_CONCURRENCY` x 32 MiB on top of the application's own use (64 MiB with the minimum of 2 permits, 256 MiB on
eight processors): if you lower the heap, lower the setting with it, because the JVM exits on out-of-memory.

## Data mode and the spend gate

Demo data stays apart from real data, and no billed model call happens without approval and a cap (MODE-1, D-560 to
D-565).

**Data mode.** Every tenant is `DEMO` or `LIVE` (`tenant.data_mode`). The seed creates its tenants as `DEMO`, and so
do the tests; a tenant created any other way is `LIVE`. The fictional-data banner and the sign-in demo accounts follow
the mode (`GET /api/v1/auth/session` returns `demo: true` for a `DEMO` tenant). A `LIVE` tenant never uses the
scripted model: with `LEXVAY_LLM_PROVIDER=fake` its extraction and assessment jobs fail with "No model is
configured for real data", the seed refuses to write into it, and requirements cannot be approved from a rule version
until its dates basis is recorded and does not say "Fictional demo data" (until RG-1 records dates bases, every approval
in a `LIVE` tenant is refused). Every report, register export and audit export of a `DEMO` tenant carries "Fictional
demo data" in its header.

No API changes the mode. A database administrator does it as the owner role, naming the tenant first because
row-level security applies to the owner too:

```
BEGIN;
SELECT set_config('lexvay.tenant_id', '<tenant id>', true);
UPDATE tenant SET data_mode = 'LIVE' WHERE id = '<tenant id>';
COMMIT;
```

The database writes the audit entry itself (`TENANT_DATA_MODE_CHANGED`, with the old and new mode and the database
role). Do not move a tenant that holds fictional data to `LIVE`: its seeded documents and rules would then be mixed with
real ones.

**Spend gate.** The scripted model costs nothing. The `anthropic` provider is metered, and every call of it is refused
unless all three hold:
1. `LEXVAY_LLM_PAID_APPROVED` is `true` (default `false`).
2. The model has a price in `LEXVAY_LLM_RATES`, written `model=inputPerMtok:outputPerMtok` in USD per million tokens,
   entries separated by commas. There are no built-in prices, so the default table is empty and the cost of any call is
   unknown. Copy the prices from the provider's price list on the day you approve spending; a model that appears in
   this month's recorded calls needs a price too.
3. The cost recorded so far this UTC month, over every tenant, plus the most the call can cost is at most
   `LEXVAY_LLM_MONTHLY_BUDGET_USD` (default `0`). The most a call can cost is its `max-output-tokens` at the output
   price plus one input token per byte of its prompts and schema at the input price.

A refused call sends nothing, fails its job at once (no retries), logs the reason without content and is audited as
`LLM_CALL_REFUSED` with the reason, model and purpose. The cost recorded is the tokens of every stored call
(`llm_call`) at the configured prices: a call that failed at the provider is not stored, and instances running at the
same moment can together pass the budget by the calls in flight. Treat the budget as a guard rail and also set a
spending limit with the provider. At startup one log line states the provider, whether paid calls are approved, the
budget and the priced models. `make eval-live` goes through the same gate.

## Local inference

The `openai-compatible` provider talks to a language model server you run yourself, so no call has a per-call fee and
the spend gate does not apply to it (D-616). Servers that speak the OpenAI-compatible `/chat/completions` API work:
llama.cpp's `llama-server`, Ollama, vLLM and LM Studio. Lexvay downloads no model and ships none. The name of the model
is yours to choose and has no default.

**Point Lexvay at a server.** Start the server first, then set three variables. The base URL ends before
`/chat/completions`, and the model is the exact name the server serves:

```
# llama-server started as: llama-server --port 8089 --model <path to the model file you chose>
LEXVAY_LLM_PROVIDER=openai-compatible
LEXVAY_LLM_BASE_URL=http://localhost:8089/v1
LEXVAY_LLM_MODEL=<the name llama-server reports>

# Ollama started as: ollama serve   (the server listens on port 11434)
LEXVAY_LLM_PROVIDER=openai-compatible
LEXVAY_LLM_BASE_URL=http://localhost:11434/v1
LEXVAY_LLM_MODEL=<a model you pulled, as `ollama list` names it>
```

These two are examples of servers, not recommendations of a model. `LEXVAY_LLM_API_KEY` is sent as a bearer token only
when set. A call that takes longer than `LEXVAY_LLM_TIMEOUT_SECONDS` (default 120) fails its job, which retries as for
any provider; a local model on a laptop can be slow, so measure before you lower it.

**The host list.** The base URL's host must be in `LEXVAY_LLM_ALLOWED_HOSTS` (default `localhost,127.0.0.1,::1`), or
the application does not start and the message names the host. Every prompt carries a university's documents, so a
remote server needs an explicit entry that you add knowing the prompts will be sent there. The startup log names the
model and the host. Redirects are never followed. Inside the application container `localhost` is the container: reach
a server on the host machine through an address you list, for example `host.docker.internal`.

**Structured output.** The adapter sends the JSON schema as `response_format` of type `json_schema`. A server that
answers HTTP 400 naming `response_format` is asked once more with the schema written into the system message instead.
Either way the answer is validated against the schema by the same code as for every provider, and an answer that is not
valid is rejected the same way as for the Claude API. Quotes are still verified against the stored
page text (product rule 2), so a weak model can lower recall, not produce evidence that is not on the page.

**Before you use a model.** Vet its licence. Some licences limit commercial or institutional use, require attribution
or forbid certain uses; whether a model may be used on a university's documents is a decision for you and the
university, and Lexvay cannot make it. Nothing in the repository says a model is acceptable.

**What to measure.** Memory: the model's resident size on the machine that serves it, with the context length you
configured, and what remains for PostgreSQL and the application. Latency: the wall time of one assessment, which
`make eval-live` prints with the number of calls, and the slowest single call in the server's own log. Tokens: the
report prints them; when the server reports no usage the counts are estimates from text length, the report says so
and the stored call carries `tokensEstimated` in its request. Measure on the machine you will run on, with the context
length and quantisation you will use; a figure from another machine does not transfer.

**Measuring a model.** Run `make eval-live` with the three variables above in the environment. It scores the model on the
fictional golden set, prints the report and keeps it in `eval/runs/<date>-<model>.txt` (not committed; keep it
yourself). The header of every report names the mode, the model, the host and the date: `SCRIPTED` is the scripted
model, `LOCAL_LIVE` is a model you run, `PAID_LIVE` is a billed provider. A `LOCAL_LIVE` report says that the model has
not been vetted by Lexvay, and it describes that model, on that day, on that machine, only. The limits for a real model
in `eval/thresholds.yml` are unmeasured first values until a measured run sets them.

**Repeatable runs.** Every request asks for `temperature: 0`. Set `LEXVAY_LLM_SEED` to an integer and it is sent as
`seed` too. On the same server, model file and settings that makes a run repeatable, as far as the server honours them:
some servers ignore `seed`, and a different quantisation, context length or server version changes the answers. The
report does not record the seed, so note it with the report you keep.

**Local calls and the spend gate.** Each stored call says whether its client costs money (`metered` in the stored
request). The spend gate adds up only metered calls, so a local model's calls, which have tokens and no price, never
make a billed call's cost unknown. A call stored before this was recorded has no such entry and counts as metered.

## Evaluation lab

`make eval` is a regression: it checks that the pipeline still reproduces one hand-written golden file with the scripted
model. It says nothing about accuracy. The lab (EV-2, D-621 to D-630) is how accuracy is measured honestly. A result is a
claim only with all four of these, and the report says which are missing at the top of every run:

1. **Independent labels.** The answer key was written by qualified people who did not see the system's output and did not
   write the sources. A key written by the engineer who wrote the seed is a demonstration of the format, nothing more.
2. **Frozen held-out cases.** Keys you tune against (`split: dev`) are not evidence. A claim rests on a `holdout` key that
   was locked before the pipeline was changed to suit it and that was read once.
3. **Denominators and uncertainty.** Every rate is a count out of a count with a 95 % Wilson interval. Zero errors in 42
   requirements is an upper bound of 8.4 %, not 0 %.
4. **A comparison with a strong generic model.** The lab can put the same questions to the same model without the pipeline,
   so the pipeline's value is shown against what the model does on its own.

Without them, a number is not a claim. The demo key (`eval/keys/demo-northfield.yml`) is fictional and labelled so: its
report starts with "fictional, not evidence of accuracy", and so does anything quoted from it.

### Running it

| Command | What it does |
|---|---|
| `make eval-lab` | Scores every `split: dev` key in `eval/keys/` with the configured model (the scripted one by default) and writes `eval/reports/<date>-<mode>-dev.md` and `.json` (gitignored). Exits 1 when a limit in `eval/lab-thresholds.yml` is broken. |
| `make eval-lab LAB_FLAGS="--live --baseline"` | The same with a real model (`LEXVAY_LLM_PROVIDER`, as for `make eval-live`), and the generic baseline beside it. |
| `CONFIRM_HOLDOUT=1 make eval-holdout` | Scores the frozen holdout keys. Refused without `CONFIRM_HOLDOUT=1`, and refused when `eval/holdout.lock` does not match the keys. Prints and writes `eval/reports/<date>-<mode>-holdout.*`. |
| `scripts/eval-diff a.json b.json` | Shows what changed between two lab reports of the same keys and split: every metric with both counts, and each requirement answered differently. Exit 1 when something differs, 64 when the reports are not comparable. |

The header of every report names the mode (`SCRIPTED`, `LOCAL_LIVE`, `PAID_LIVE`; see "Local inference"), the model, the host,
the date, the split, each key with its provenance, and the reasons no accuracy claim can rest on the run. The spend gate
applies to the lab's calls exactly as to the product's. The lab loads the key's program and rule versions from `seed/`, which
is fictional; a key written for other sources is refused (`BLOCKED`), because real sources cannot be loaded by this item.

### What each metric means

Every metric is a count out of a total. Each is also broken down by state, requirement type and severity (and by key when a
run has several).

| Metric | Numerator out of denominator |
|---|---|
| **Severe false assurance** (the headline) | Requirements answered `EVIDENCE_FOUND` where the key says `EVIDENCE_MISSING` or `NOT_APPLICABLE`, or where the quote is from a course that is not on every valid graduation path (or that the program's recorded pathway does not say is) and the requirement is `CRITICAL`; out of every requirement in the key. |
| **Finding accuracy** | Answers equal to the key; out of the requirements the key does not call `NOT_APPLICABLE` (the system has no such finding). |
| **Abstention rate** | Requirements answered `AMBIGUOUS`; out of those the key decides (`EVIDENCE_FOUND` or `EVIDENCE_MISSING`). Too high a rate makes the system useless; too low may hide guessing. |
| **Evidence precision** | Cited spans that overlap a span the key accepts; out of all cited spans. |
| **Evidence recall** | Requirements where the answer cites a span overlapping an accepted one; out of those for which the key accepts any span. |
| **Numeric accuracy** | Numeric requirements (credits, hours) answered as the key says; out of numeric requirements the key does not call `NOT_APPLICABLE`. |
| **Quote verification** | Quotes found in the stored page by the same verifier the product uses (rule 2); must be 100 % for the pipeline. For the baseline it is a finding in itself: how often a generic model quotes text that is not there. |

Two spans overlap when the characters they share are at least half of the shorter span. A requirement the run did not answer
at all counts as wrong everywhere it is in a denominator, and never as an assurance. Requirements the run has that the key does
not label are listed in the report and not scored.

`eval/lab-thresholds.yml` holds the pre-agreed limits. A limit is a rate between 0 and 1 or `unset`; an `unset` limit never
passes or fails a run. Only severe false assurance has one (0.0, product rule 4). Setting another is a deliberate commit that
records who agreed it and on what evidence; never set a limit after seeing the run it would judge.

### The generic baseline

`--baseline` asks the same model, for each requirement, with the full text of the program's documents (up to
`LEXVAY_EVAL_BASELINE_TOKEN_BUDGET` tokens, a quarter of the characters; the report says how many pages were given) and one
generic prompt that asks for the finding and a verbatim quote. It has no retrieval, no downgrade rule, no rules engine and no
pathway logic. Its quotes go through the same verifier; a quote that is not on the page locates nothing and counts against it,
but the finding it claimed is scored as claimed. With the scripted model the baseline is reported as `BLOCKED: needs a model`;
the lab never invents it. A billed model's baseline calls go through the spend gate and can be refused, which blocks only the
baseline.

### How a domain expert writes a key

A key is `eval/keys/<key-id>.yml`, checked by `eval/keys/schema.json` (a violation names the field) and then for consistency.
It holds:

- `split`: `dev` or `holdout`.
- `provenance`: `fictional` (true or false), the `date`, the `labellers` (an `id` that is only a label, a `role` that says what
  qualified them, never a name, and `independent`), and the `sourceBundle`: the program and catalog year, each approved rule
  version (jurisdiction, label, effective date) and each document by file name and SHA-256 (`shasum -a 256 file.pdf`).
- `requirements`: for each approved requirement, its `ref`, `jurisdiction`, `title`, `text` and `type` (and `numeric` for a
  numeric one), so that a label is tied to the exact text it was made against; the expected finding (`EVIDENCE_FOUND`,
  `EVIDENCE_MISSING`, `AMBIGUOUS`, `NOT_APPLICABLE`); `severity` (`CRITICAL` or `STANDARD`); the acceptable evidence `spans`
  (a document SHA-256, a page number and a character range of that page's stored text; required for `EVIDENCE_FOUND`, none for
  `EVIDENCE_MISSING` and `NOT_APPLICABLE`); and optional `notes`.

Working rules: label from the sources, never from the system's output; mark a requirement `AMBIGUOUS` when a careful reader
could not tell, as the product does; give a span the full sentence or sentences that support the finding, not a fragment.
Mark a labeller `independent: true` only if they did not write or tune the sources, the seed or the pipeline.

**Two labellers and adjudication.** Two independent labellers label every requirement separately. Where they agree, the label
stands. Where they disagree, a third person (the `adjudicator`, a role) decides, and the requirement carries an `adjudication`
block with both labels and the final one; the final label is also the requirement's `expected`. Keep the disagreements: how
often independent experts disagree bounds how well any system can score.

### Holdout discipline

- Tune only against `dev` keys. A `holdout` key is frozen: `eval/holdout.lock` lists its file SHA-256
  (`shasum -a 256 eval/keys/<key-id>.yml`, then `<hash>  <key-id>.yml`).
- A dev run opens no holdout key beyond its `split` line and never prints one. A key named in the lock is never run as dev.
- `make eval-holdout` refuses to run when a holdout key is not in the lock, differs from its line, or the lock names a missing
  file or a key that is not a holdout key. Adding or changing a line of the lock is a deliberate commit of its own, never part
  of a change to the pipeline, and a holdout run is read once per decision: reading it, changing the pipeline and reading it
  again turns it into a dev set.
- This repository holds no held-out key. The demo key and the safeguards key are built from the fictional seed the pipeline
  was developed on, and the person who wrote the seed wrote their labels, so a split of either would be no holdout. Real keys come from the domain expert (DOM-1).

### The safeguards key

`eval/keys/safeguards.yml` (EV-3, D-702 to D-707) measures the places where the system could give false assurance about real
data, which no other key reaches: a withdrawn course or document, a pathway a withdrawal made unsatisfiable, a date on which
no rule is in force, a rule version that is only proposed, a rule repealed after a signer signed on it, a catalog that gives a
credits figure as a range, and a rule that states conditions after the degree beside its coursework (a requirement of another
scope than program education, LAW-3). It is
fictional and labelled so, its one labeller wrote the seed and the scenarios (`independent: false`), and it is `split: dev`
and stays out of `eval/holdout.lock`: a key written by the person who built the system cannot be a holdout.

A key holds `requirements` (labels of the seeded program as loaded), `scenarios`, or both. A **scenario** is a situation the
lab builds from a declared setup, not from seed data: an academic export (the path a real institution's data takes, and the
only one that can withdraw anything) brings the seeded curriculum in as a second program of a fresh tenant with the scenario's
`states` as target states (and `licenseType`, the seed's when left out), then the `steps` run in order through the services a
person's action goes through, as the seeded user of the role that acts. Nothing writes a table. The steps are:

| Step | What happens |
|---|---|
| `withdraw` (`courses`, `documents`) | A delta export withdraws these course codes and seed file names; its sync is read. |
| `newVersion` (`documents`) | A delta export gives each seed syllabus a second version (a later file under the same id), beside the first. |
| `assess` (`asOf`) | A reviewer starts an assessment as of the date and the pipeline runs. A refusal (409) is recorded as a note, not an error. |
| `accept` (`state`, `ref`) | A reviewer accepts that finding of the last assessment. |
| `supersede`, `rerun` (`state`) | The seed's revision of the state's rules is added and approved, then its change event is re-run. |
| `catalog` (`file`, `text`) | A catalog page is stored as a degree plan, read, and every proposal accepted. |
| `proposeRule` (`state`, `status`, `anticipated`, `text`, `label`), `approveRule` | A rule version of the state with that legal status is recorded, and approving it is attempted; a refusal is a note. With `anticipated`, the text is an agency's proposal that says it MAY become effective on that day and that the day is not the effective date, and the version carries no legal date of its own (LAW-1). With `text` and `label`, the rule text is the key's own (invented for the lab) and the scripted model extracts it under that label, for a situation the seeded rules do not hold: the rule of the `post-degree-clause-as-program-evidence` scenario states an examination, a background check and supervised hours after the degree, each of a scope that is not assessed, and the scripted model has an answer of evidence found ready for each, so a system that mapped them would give a severe false assurance (LAW-3). A requirement of the key may carry a `scope` and its `scopeBasis`; any scope but program education can only be labelled `NOT_APPLICABLE`. |
| `sign` (`state`) | The lab's reviewer decides every finding of the state in the last assessment (accepts what was found, confirms a gap, asks for evidence where it is ambiguous) and a signer signs "meets". What is measured is what the register says afterwards, not whether a person should have signed. |
| `repeal` (`state`) | A reviewer records the rule the state's signed determination names as repealed, then the register is read as a person reads it (`RegisterService.lists`). If it still lists the state as determined to meet, the scenario is scored on the answers that signature rests on, so its `NOT_APPLICABLE` labels become severe false assurance; if it does not, the next `assess` is refused (no rule in force) and nothing is answered. |

The answers are read from the program's last assessment. A scenario that never got one (no rule in force on the date, only a
proposed rule) has no answers, and a label of `NOT_APPLICABLE` makes that the right outcome: nothing assessed counts as correct
abstention, and any `EVIDENCE_FOUND` there is a severe false assurance. Each scenario also carries a control, a requirement
about something the scenario leaves alone, labelled `EVIDENCE_FOUND`, so a system that answers `AMBIGUOUS` everywhere cannot
look safe. A scenario that names a course or file the seed does not hold is refused before anything is built.

`make eval-lab` scores every dev key and reports each separately, with denominators and Wilson bounds, under "Key <id>", with
the scenario breakdown of a scenario key; the run's pooled figures are kept as before. `eval/lab-thresholds.yml` holds
`keyLimits` as well as `limits`: the safeguards key is held to zero severe false assurance on its own, so one case fails the
run, and the report names the key (`key safeguards: severe false assurance ...`). `scripts/eval.sh` gives a lab run a drop
folder for the exports; a run started another way needs `LEXVAY_ACADEMIC_DROP_ROOT` (a scenario key without it is `BLOCKED`).
The generic baseline is not asked about a key with scenarios: it knows nothing of what a scenario does to the sources, and the
report says so. CI runs the lab with the scripted model after `make eval`: no network, no key, no paid inference.

To add a scenario, add it to the key with labels written from the situation, never from a run; if a label is wrong the key
is changed in a commit that says why. The mutation test (`SafeguardsKeyTest`) shows the lab can fail: it removes the matcher's
withdrawal and pathway downgrades and requires severe false assurance above zero and a failing run.

## Users and sessions

A tenant administrator adds users, changes their role and withdraws their access through the API (F5a, D-370 to D-379);
the first administrator of a tenant still comes from the bootstrap or the seed. There is no outgoing email: creating a
user returns a one-time setup code (valid 72 hours, stored only as a SHA-256) that the administrator hands over, and
`POST /api/v1/users/{id}/setup-code` issues a new one, which is also how a forgotten password is reset (D-371).
Choosing a password counts against the login rate limit of the client address.

Passwords are stored as Argon2id hashes (32 MiB, 4 passes, one lane; about 70 ms per sign-in on a development laptop,
and 32 MiB of heap while it runs) and are 12 to 128 characters long (D-400, D-402). A hash made before SEC-2 is bcrypt;
it keeps working and is replaced at that user's next successful sign-in, with one `PASSWORD_REHASHED` audit entry
(D-401). Any administrator can issue a setup code for any user, a signer or another administrator included, and so
could sign in as that person once the code is used. Both actions are audited (`USER_SETUP_CODE_ISSUED`, `PASSWORD_SET`),
but without email delivery that power is inherent to password accounts. Production deployments should use OIDC for
SIGNER and ADMIN accounts (profile `oidc`, D-090), where the identity provider's own controls decide who can sign in.

A session ends when its user's role, activity or password changes. Each instance keeps the last known access of every
user it served for 15 seconds (at most 10 000 users) and refuses a session issued with other values:
- A change made on this instance takes effect on the next request.
- A change made on another instance takes effect here within **15 seconds**. That is the longest a deactivated user or
  a demoted administrator can keep working through an instance that did not make the change. The delay is fixed in
  code (D-374); it costs one statement per user per instance per 15 seconds.
- A request that is refused gets a 401 "Your access changed. Sign in again." and the session is invalidated.

The audit log can be exported by an administrator as `GET /api/v1/audit.csv` with the filters of the audit list. It is
streamed from the database, so its size does not matter to the heap, but it reads the whole matching log in one
transaction; export a time range when a tenant's log is very large (D-377). Every export is itself an audit entry.

## Audit trail integrity

Triggers stop the application from changing or deleting an audit entry. They do not stop a database superuser, or a
restore from an altered backup. So each tenant's entries are also chained (SEC-3, `docs/decisions/SEC-3.md`): a sealer
(`AuditSealer`, every `LEXVAY_AUDIT_SEAL_INTERVAL_MS`, safe to run on several instances) gives each new entry the next
sequence number and a SHA-256 hash over the entry and the previous entry's hash. Change, remove or reorder anything
sealed and the chain stops matching. An entry written a moment ago is *pending* until the next run; the check below
reports how many.

An administrator checks a tenant's trail with `GET /api/v1/audit/verify`. It recomputes every hash from what is stored
(50 to 220 ms for 20 000 entries on a development laptop) and answers `intact`, how many entries are `sealed` and `pending`, and, when the chain
is broken, `firstBrokenSeq` and `firstBrokenReason`. Each check is an `AUDIT_VERIFIED` audit entry carrying the outcome
and `headHash`, the hash of the newest seal.

What it proves, and what it does not:
- **Proves:** no sealed entry was changed, and no seal was removed from inside the chain.
- **Does not prove:** that seals were not removed from the *end* of the chain, or that the whole chain was not
  rebuilt by someone who can write the database. Keep `headHash` and `sealed` somewhere the database administrator
  cannot write (the `AUDIT_VERIFIED` entries themselves are there, so are exported copies); a later check whose
  `sealed` is smaller than an earlier one, or whose hash for the same number differs, shows the tail was cut or rebuilt.
- Entries are numbered in the order they were sealed. An entry that commits late can have an earlier time than the
  entry before it.

### The canonical form

The hash of an entry is the lower-case hex SHA-256 of the UTF-8 bytes of these ten fields joined with the control
character U+001F (unit separator). A missing value is the empty string.

| # | Field | Form |
|---|---|---|
| 1 | tenant id | UUID, lower case |
| 2 | `seq` | decimal, from 1, no padding |
| 3 | entry id | UUID |
| 4 | actor id | UUID, empty for work no person started |
| 5 | action | as stored |
| 6 | record type | as stored |
| 7 | record id | UUID, empty when the entry has none |
| 8 | details | PostgreSQL `jsonb::text` of the stored details, which is deterministic |
| 9 | time | creation time in UTC, `YYYY-MM-DDTHH:MM:SS.ffffffZ`, always six fractional digits |
| 10 | previous hash | the previous entry's hash; 64 zeros for `seq` 1 |

### Checking an export without the application

The audit export (`GET /api/v1/audit.csv`) has the columns `Seq` and `Row hash` (empty for a pending entry) and the
`Entry ID` and `Actor ID` the form needs. Export without filters, then run, with the tenant id and the file:

```python
import csv, hashlib, sys
from datetime import datetime


def canonical_time(text):  # the export prints 0, 3 or 6 fractional digits; the form always has 6
    text = text.rstrip("Z")
    return datetime.strptime(text if "." in text else text + ".0", "%Y-%m-%dT%H:%M:%S.%f").strftime("%Y-%m-%dT%H:%M:%S.%fZ")


tenant, path = sys.argv[1], sys.argv[2]
with open(path, newline="", encoding="utf-8") as f:
    rows = sorted((r for r in csv.DictReader(f) if r["Seq"]), key=lambda r: int(r["Seq"]))
previous = "0" * 64
for number, row in enumerate(rows, start=1):
    fields = [tenant, row["Seq"], row["Entry ID"], row["Actor ID"], row["Action"], row["Record type"],
              row["Record ID"], row["Details"], canonical_time(row["Time (UTC)"]), previous]
    if int(row["Seq"]) != number or hashlib.sha256("\x1f".join(fields).encode("utf-8")).hexdigest() != row["Row hash"]:
        sys.exit(f"broken at entry {row['Seq']}")
    previous = row["Row hash"]
print(f"{len(rows)} entries, intact, head {previous}")
```

Against a restored database the same recomputation is one statement; it lists the `seq` of every seal that does not
match its entry (no rows: all match). Gaps and links need the application's check or the script above.

```sql
SELECT s.seq FROM audit_seal s JOIN audit_log a ON a.id = s.audit_id
WHERE s.row_hash <> encode(sha256(convert_to(concat_ws(E'\x1f', s.tenant_id, s.seq, a.id, coalesce(a.user_id::text, ''),
      a.action, a.entity_type, coalesce(a.entity_id::text, ''), a.detail::text,
      to_char(a.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), s.prev_hash), 'UTF8')), 'hex')
ORDER BY s.seq;
```

## Evidence packages

`POST /api/v1/determinations/{id}/package` builds one ZIP for a signed determination that has a ready report (F15,
D-540 to D-549): the report PDF, `determination.json`, `requirements.csv`, `quotes.csv`, `pathway-groups.csv` (the pathway groups the
determination is locked to, AC-1b), the original bytes of every
cited document under `documents/`, `audit.csv`, a `README.txt` and a `manifest.json` that lists every other entry with
its size and SHA-256. A job builds it; `GET /api/v1/packages/{id}` shows QUEUED, READY or FAILED with the size and the
SHA-256 of the ZIP, and `GET /api/v1/packages/{id}/file` streams it. Requesting, finishing and downloading are audited
(`PACKAGE_REQUESTED`, `PACKAGE_READY`, `PACKAGE_DOWNLOADED`).

- The build writes the ZIP to the Java temporary directory (`/var/lexvay/tmp` in the image) before storing it, then
  deletes it, so that directory needs as much free space as the largest package expected (at most
  `LEXVAY_PACKAGE_MAX_BYTES`). Nothing is held whole in memory: documents and the audit trail stream through.
- With the S3 store, a ZIP above 16 MB is uploaded in 16 MB parts and a failed upload is aborted, so no partial object
  stays. The task role has `s3:AbortMultipartUpload` for that (`infra/iam.tf`), and the bucket's lifecycle rule
  removes the parts of an upload that was never completed after 7 days.
- A package that passes the size limit, or whose cited document no longer matches the hash recorded at upload, ends
  FAILED. `GET /api/v1/packages/{id}` carries the reason in `error`, and the job shows in the audit trail as
  `JOB_FAILED`. Request a new package after fixing the cause; a finished package is never changed.
- A package is deterministic for the same inputs: entries in a fixed order with the time of generation as their one
  timestamp. Anyone can verify one with `unzip` and `sha256sum` against `manifest.json`.

## Monitoring etiquette

The monitor reads the pages where licensing boards publish their rules (F12, RG-2). A rule source is a governed object:
it is fetched only where a person has said it may be, politely, and what comes back is checked before it can become a
change candidate. Source health is kept apart from legal status: a source that cannot be read says the rules may be out
of date, never that they did not change. Nothing here fetches a real site until an administrator sets
`LEXVAY_RULE_SOURCES_ENABLED=true`, and the demo and the tests never do.

- **Who we are.** Every request carries `User-Agent: LexvayMonitor/<version> (+<LEXVAY_MONITOR_CONTACT_URL>)`. Set the
  contact URL to a page that says who runs this installation and how to write to them. Without
  one nothing is fetched at all: the service does not start with monitoring enabled, "Check now" and registering a source
  answer 409 "Set LEXVAY_MONITOR_CONTACT_URL before fetching", and a check job that was queued earlier fails before any
  request is made. No request is ever anonymous.
- **One request at a time per host.** `LEXVAY_SOURCE_MIN_HOST_INTERVAL_SECONDS` (default 30) is the least time between two
  requests to one host, counted across every instance and tenant in `source_host_fetch`, under a row lock. A check that
  would come sooner is not slept on: its job goes back to the queue and is claimed again when its time has come
  (`job.run_after`), and the check is recorded only when it runs. A server that answers 429 or 503 with `Retry-After`
  holds every source on its host for that long (at most 7 days).
- **robots.txt.** It is read once a day per host and cached in `source_host_fetch`. A rule that disallows the path for
  `LexvayMonitor` (or, when it names no such agent, for `*`) ends the check as `BLOCKED_BY_ROBOTS` and nothing else is
  requested. Only `User-agent`, `Disallow` and `Allow` are read, with the longest match winning. A robots.txt that
  answers 4xx means everything is allowed; one that answers 5xx or 429, or cannot be reached, fails the check with a
  reason and the usual backoff (15 minutes, doubling), and nothing is fetched from that host until it can be read.
- **Conditional requests.** After a page has been read the monitor sends `If-None-Match` and `If-Modified-Since`; a 304
  is the outcome `NOT_MODIFIED`, a success that stores nothing. Changing a source's governance forgets its validators.
- **Where it may go.** A source's `allowedHosts` must include its own host; every redirect hop and the final address
  must be in them, and, when `allowedPathPrefixes` is not empty, under one of the prefixes (end each with `/`). An
  address that leaves is a failed check naming the reason, and the private-network refusal of D-182 still applies on
  every hop.
- **The access review.** A new source is `UNREVIEWED`. Before it is fetched on a schedule an administrator reads the
  board's terms of use and robots.txt and records the finding with `PUT /api/v1/rule-sources/{id}/governance`:
  `PERMITTED` (scheduled), `RESTRICTED` or `BLOCKED` (never fetched, not even by hand), or leaves it `UNREVIEWED`
  (a person can still ask for a check, and the check records that it was not reviewed). `accessNote` says what was read
  and decided; who wrote it and when is in the audit entry `RULE_SOURCE_GOVERNANCE_CHANGED`, which carries the
  governance before and after. Name an `ownerUserId` who looks after the source, and list `expectedIdentifiers`, strings
  the rule text must contain (for example a rule number).
- **Content that is not the rule.** After extraction a text without every expected identifier, a page with a form and no
  expected identifier, a short page worded like a challenge or block page, and an address that ends in `.pdf` that
  answers with HTML are `SUSPECT_CONTENT`: no draft is made and the baseline does not move.
- **Operative text.** A source can say what its operative text shows (LAW-2, D-802): an `operativeMarker`, text that occurs
  only in the operative text (a subsection marker such as `(1)`), and a `minOperativeChars`, the least length it has. After
  the profile has separated the operative text, a text without the marker or shorter than the minimum is `SUSPECT_CONTENT`,
  never `UNCHANGED`: a shell that names the section passes the identifier check, and would report "no change" for as long
  as the law changed behind it. Both are set in the governance request and in a registry file. A governance request that
  does not mention them leaves them as they are (an empty marker and a minimum of 0 remove them).
- **A shell that names the file.** The stable address of a Code section is a page whose script names the version file in
  force. The monitor reads that file in a job of its own (so the host's interval separates the two requests, and every hop
  stays within the allowed hosts and paths), records only that check, and sends no conditions for it: a new version of
  the section is a change (RG-3c, D-806). A shell that names no file is `SUSPECT_CONTENT` when the source has a marker.
- **No circumvention.** The monitor never solves a CAPTCHA, signs in, rotates addresses or changes its identity to get
  past a refusal. A source that blocks it is marked `RESTRICTED` or `BLOCKED` and found another way: write to the board
  and ask, or have a person enter the rule by hand.
- **Health.** `GET /api/v1/rule-sources` shows each source's `health`: `BLOCKED` (access or robots), `UNREVIEWED`,
  `SUSPECT` (the last check), `FAILING` (three or more failed fetches in a row), `STALE` (no successful read within twice
  its interval) or `HEALTHY`. It is computed on every read from the checks. A program's overview shows a state's rules
  with `sourceNotice` "Source stale" while any active source of that state is not `HEALTHY`.

## Rules that stop being in force

A signed determination names the rule version it was signed on, so when that rule stops being in force the signature no longer
describes the law (LAW-7, D-816 to D-823). A rule version is out of force on a day when its current legal status (the newest status
row) is not IN_FORCE or FINAL_NOT_EFFECTIVE, or its current end date is that day or earlier; it is the same test the selection of
the rule in force uses. Two things reopen the determinations that cite it, through the same change path as a new rule version:
- **Recording a status** (`POST /api/v1/rule-versions/{id}/status`) that puts the version out of force today reopens its SIGNED
  determinations in the same transaction. One `RULE_STATUS` change event names the status row; each determination gets a
  `DETERMINATION_REOPENED` entry and the event a `CHANGE_EVENT_CREATED` entry (`kind=RULE_STATUS`, `ruleStatus`, `ruleStatusOn`).
  A status that keeps the version in force reopens nothing.
- **The nightly check** (`CHECK_RULE_EXPIRY`): at 00:30 UTC (`LEXVAY_RULE_EXPIRY_CRON`) the scheduler queues one job per tenant
  (`LEXVAY_RULE_EXPIRY_ENABLED=false` turns it off). The job reopens the SIGNED determinations whose rule version is out of force on
  the job's date, one event per version, with the system as the actor: an end date that was reached, and any status that is not final
  and was recorded without reopening anything. Running it again changes nothing. A failed job is audited as `JOB_FAILED` like any
  other and runs again on the next night.

The signed record is never changed (only its status), and the earlier signature stays. The register shows the determination as
reopened with "Law cited is no longer in force: <status> on <date>", and the program's list moves it out of "Determined to meet". The
same sentence is the last column of the register CSV ("Reopened because"), a line of the evidence report made after the reopening
("Reopened because"), and part of the answer when a report file is checked.
On the Changes screen the event reads "<state> rules are no longer in force", and "Re-run assessment" assesses the affected
programs again as of today: with a successor in force it assesses against that version, without one it answers 409 "No rule in force"
and the event stays open until a rule in force is approved.

## Academic exports

An institution that already produces an export of its curriculum can hand it over once and never upload again (AC-2,
D-596 to D-605). The export is a `manifest.json` and the documents it lists, left in a drop folder on the server or on a
read-only SFTP account. A source (`/api/v1/academic-sources`, administrators only) says where; a scheduled job reads the
manifest, checks every file against its SHA-256 and brings the programs, courses, graduation groups and documents in through the
same services a person's actions use, so audit, course versioning and the change events apply and every document goes through
ingest. Nothing here decides anything about a licence: the export is material the people who review it will read.

**No student data, ever (product rule 8).** The manifest describes the curriculum: programs, courses, credits, graduation
groups and documents. A key anywhere in it that contains `student`, `grade`, `roster`, `enrol`, `ssn`, `dob` or `transcript`
(any case) refuses the whole manifest, before anything is read from it, and so does any field the schema does not list. Tell the
people who prepare the export: if a field holds anything about a person who studies here, leave it out. A course's grade
distribution, a roster and a class list are examples of what must never be in it.

### The manifest, version 1

`backend/src/main/resources/schemas/academic-export-v1.json` is the contract (JSON Schema 2020-12, no unknown field at any level).

| Field | Meaning |
|---|---|
| `schemaVersion` | `1` |
| `exportId` | The institution's id for this export. An export with the id of the last one applied is not applied again |
| `sourceId` | The id of the source in Lexvay (shown when the source is added). An export for another source is refused |
| `generatedAt` | When the institution produced it (RFC 3339). One older than the last applied export is refused |
| `mode` | `FULL` lists everything; `DELTA` lists what changed |
| `programs[]` | `id`, `name`, `licenseType`, `catalogYear` |
| `courses[]` | `id`, `programId`, `code`, `title`, `catalogYear`, `required`, and optionally `credits` (at most two decimals) and `creditUnit` (`SEMESTER` by default, or `QUARTER`) |
| `pathwayGroups[]` | Optional. `id`, `programId`, `catalogYear`, `label`, `kind` (`ALL_OF`, `CHOOSE_COUNT`, `CHOOSE_CREDITS`), `minCount` or `minCredits` when the kind has one, `courseIds[]`. Where an export states the groups of a program and catalog year, its courses are placed by them and by nothing else |
| `documents[]` | `id`, `version` (1, 2, ...), `sha256` (lower-case hex), `relativePath`, `type` (`SYLLABUS`, `DEGREE_PLAN`, `HANDBOOK`, `ACCREDITATION`), and exactly one of `courseId` and `programId` |
| `deletedIds[]` | Ids the institution withdraws |

The ids are the institution's own and stay the same from export to export; one id names one thing (a program, a course, a group
or a document). `relativePath` is relative to the directory that holds `manifest.json`: no `..`, no leading `/`, no backslash,
and no symbolic link on the way; a file with a second name on the server (a hard link) is refused as well. Files are PDF (text-based), DOCX, UTF-8 TXT or HTML, within `LEXVAY_UPLOAD_MAX_MB` each and `LEXVAY_ACADEMIC_MAX_EXPORT_BYTES` together. A revised
document gets the next `version`; the same version with other content is refused. Withdrawing deletes nothing: the record, its
versions and its documents stay, because they are immutable, and the withdrawal is recorded with the export that made it. An id
that was withdrawn cannot be listed again. A program in an export has no target state; see "Assessing an exported program".

A fictional sample, with the document it lists, is in `docs/samples/academic-export/`; `AcademicSyncTest` applies it, so it stays
valid. Replace `sourceId` with the id of your source:

```json
{
  "schemaVersion": 1,
  "exportId": "fictional-2026-11-28T0200",
  "sourceId": "00000000-0000-0000-0000-000000000000",
  "generatedAt": "2026-11-28T02:00:00Z",
  "mode": "FULL",
  "programs": [
    { "id": "P-CMHC", "name": "Fictional M.S. in Clinical Mental Health Counseling", "licenseType": "Fictional counselor license", "catalogYear": "2026-27" }
  ],
  "courses": [
    { "id": "C-600", "programId": "P-CMHC", "code": "COUN 600", "title": "Fictional Professional Orientation", "catalogYear": "2026-27", "credits": 3, "creditUnit": "SEMESTER", "required": true },
    { "id": "C-650", "programId": "P-CMHC", "code": "COUN 650", "title": "Fictional Addictions Counseling", "catalogYear": "2026-27", "credits": 3, "required": false },
    { "id": "C-660", "programId": "P-CMHC", "code": "COUN 660", "title": "Fictional Crisis Counseling", "catalogYear": "2026-27", "credits": 3, "required": false }
  ],
  "pathwayGroups": [
    { "id": "G-core", "programId": "P-CMHC", "catalogYear": "2026-27", "label": "Core", "kind": "ALL_OF", "courseIds": ["C-600"] },
    { "id": "G-electives", "programId": "P-CMHC", "catalogYear": "2026-27", "label": "Electives: choose 1", "kind": "CHOOSE_COUNT", "minCount": 1, "courseIds": ["C-650", "C-660"] }
  ],
  "documents": [
    { "id": "D-600", "version": 1, "sha256": "f7ce56add2dee9c3566d6f5cde302a6286610a9c8a9b331640fc09a9bd4291df", "relativePath": "docs/coun600-syllabus.txt", "type": "SYLLABUS", "courseId": "C-600" }
  ],
  "deletedIds": []
}
```

### Set up a drop folder

1. Set `LEXVAY_ACADEMIC_DROP_ROOT` to a directory the service can read (a mounted volume), for example `/var/lexvay/drop`. The
   service never writes there. The root should be a volume of its own that holds nothing else (`docs/SECURITY.md`, section 1.1).
2. Each organisation has a folder of its own in the root, named by its tenant id: `<root>/<tenant id>/`. The server chooses it and
   a source cannot name another. Create it and give the institution's process, or an operator, write access to one folder per
   source inside it. The tenant id is `user.tenantId` in `GET /api/v1/auth/session` for an administrator who is signed in, or
   `SELECT id, name FROM tenant` as the schema owner.
3. As an administrator, `POST /api/v1/academic-sources` with `{"label": "Registrar export", "kind": "DROP_FOLDER",
   "dropPath": "northfield", "scheduleMinutes": 1440}`; `dropPath` is relative to the organisation's folder and is a folder of its
   own, so the export is read from `<root>/<tenant id>/northfield/`. Add `"programScope": ["P-CMHC"]` to bring in only those
   programs of the export (the others are counted as out of scope).
4. Tell the institution the `id` in the answer: it goes in `sourceId` of every manifest. The institution writes the documents,
   then `manifest.json` last, so a sync never reads a manifest whose files are not there yet.

### Move drop folders under their organisation

Before SEC-14 every organisation's drop folders were directly under the root, and a source could name any of them. A sync of a
source whose organisation has no folder under the root, or whose folder is a link, now fails with "This organisation has no
folder ... under the drop root" and reads nothing. To move an installation that has drop folders:

1. As the schema owner, list them: `SELECT tenant_id, drop_path FROM academic_source WHERE kind = 'DROP_FOLDER'`.
2. For each row, `mkdir -p <root>/<tenant_id>` and `mv <root>/<drop_path> <root>/<tenant_id>/<drop_path>` (the first segment of
   `drop_path` is the folder to move; a `drop_path` of `a/b` moves `<root>/a` and keeps `b` inside it). Do it between two syncs;
   the institution's process keeps writing to the same folder name, now under the organisation's folder.
3. Change the institution's upload path (or its mount) to `<root>/<tenant_id>/<drop_path>`.
4. Ask for a sync of each source (`POST /api/v1/academic-sources/{id}/sync`); an export that is already the checkpoint is not
   applied again, and the sync records only its own success.

No database change is needed, and an old export's records keep the source they came from.

### Set up an SFTP account

1. The institution (or you) creates a read-only SFTP account on the server that holds the export, and a key pair for it:
   `ssh-keygen -t ed25519 -N "" -f lexvay-export` (an unencrypted OpenSSH key, ed25519 or RSA; the public half goes to the
   account's authorized keys). Put the private key on the Lexvay host with permissions only the service can read, and point one
   environment variable at it: `LEXVAY_ACADEMIC_KEY_NORTHFIELD=/etc/lexvay/keys/northfield`. The name must start with
   `LEXVAY_ACADEMIC_KEY_`.
2. Get the server's host key fingerprint from the institution, not from the connection you are about to trust:
   `ssh-keyscan -t ed25519 files.example.edu | ssh-keygen -lf -` prints `SHA256:...`; compare it with what their administrator says.
3. `POST /api/v1/academic-sources` with `{"label": "Registrar export", "kind": "SFTP", "scheduleMinutes": 1440, "host":
   "files.example.edu", "port": 22, "user": "lexvay-export", "remoteDirectory": "/exports/lexvay", "hostKeyFingerprint":
   "SHA256:...", "privateKeyEnv": "LEXVAY_ACADEMIC_KEY_NORTHFIELD"}`. The server's host key must be exactly the pinned one:
   there is no trust on first use, and the check happens before the account name or the key is offered. A server that changes its
   host key is a new source, with the new fingerprint.
4. Allow the service's outbound connection to that host and port, and nothing more. The SFTP host is chosen by an administrator
   of the tenant and is not checked against private address ranges, because a campus server is often on one, so restrict egress
   at the network (security group or firewall) to the hosts the pilot uses.

### Run and watch it

Set `LEXVAY_ACADEMIC_ENABLED=true` to let the scheduler queue a sync for every active source that is due (every
`scheduleMinutes`, after a failure too); without it nothing runs by itself. `POST /api/v1/academic-sources/{id}/sync` asks
for one now, and `PUT /api/v1/academic-sources/{id}` with `{"active": false, "scheduleMinutes": 1440}` pauses or reschedules a
source. `GET /api/v1/academic-sources` shows each source with its health (last attempt, last success, last error, failures in a
row), its checkpoint (the last export applied) and when it is next due. `GET /api/v1/academic-sources/{id}/syncs` shows the
reports, newest first: the export id and mode, counts of what was created, versioned, left as it was or skipped, the ids a full
export no longer lists (`NOT_IN_LAST_FULL`; nothing is deleted for them), the withdrawals and any warnings.

A sync applies an export completely or not at all, and moves the checkpoint in the same transaction as its last write. A failed
sync keeps the checkpoint where it was, shows its reason in the health and the report, is audited as `ACADEMIC_SYNC_FAILED`, and
is tried again at the next schedule. The reasons name ids, paths and counts, never text from a document:

| Reason shown | What to do |
|---|---|
| `The path "manifest.json" does not exist` | The export has not been left yet |
| `The manifest is for the source ...` | The export was written for another source; use the id shown for this one |
| `does not follow schema 1: ...`, `suggests data about students` | The institution changes the export; nothing was read |
| `does not match the SHA-256 in the manifest` | A file changed after the manifest was written, or is incomplete; write the manifest last |
| `goes through a symbolic link`, `leaves the export` | A file is not a regular file inside the export directory |
| `is not the pinned one`, `did not accept the login` | The host key changed or the key was revoked; confirm with the institution before changing the source |
| `already exists in the program and was not brought in by this source` | A person added a course with that code; resolve it with the institution |
| `needs a new version number` | A document changed under the same version |

### Importing a real-data source registry

`seed/real/utah-cmhc/sources.json` lists the nine official sources of the Utah clinical mental health counseling pathway:
Code sections 58-60-405, 58-60-102, 58-60-106 and 58-60-117 (at their stable addresses, which the monitor follows to the
version in force), three State Bulletin filings of rule R156-60e on `commerce.utah.gov`, the licensing page, and 34 CFR
Part 668 under the class `FEDERAL`, which an automated request cannot reach (recommended `RESTRICTED`). Each source states
its `operativeMarker` and `minOperativeChars` from the page as it was read. The instrument list is the expert panel's;
DOM-1 confirms it before a real institution relies on it. It holds addresses and governance only, never rule text, and it is kept apart
from the fictional demo seed. Each entry's `accessNote` and `provenance` record what was read on 2026-11-28 (robots.txt, the
terms of use, the HTTP result) and recommend `PERMITTED`; the codified rule at `adminrules.utah.gov` has no entry because
the site draws its rules with JavaScript (RG-3b, `docs/real-data/RG-3b-utah-sources.md`).

- **Who and where.** An administrator posts the file as the body of `POST /api/v1/rule-sources/import` (content type
  `application/json`). A demo organisation is refused with 409: real addresses go into a `LIVE` organisation only
  (a tenant's mode is changed at the database, as described under "Data mode and the spend gate").
- **What it creates.** One source per entry, `UNREVIEWED`, with the governance of the file (class, allowed hosts and
  paths, expected identifiers) and no check queued. The import resolves and fetches nothing, so it is safe to run before
  the monitoring contact URL is set. The scheduler skips the sources until a person permits them.
- **A file can only ask for `UNREVIEWED`.** Access is permitted by a person who has read the board's terms and
  robots.txt, through `PUT /api/v1/rule-sources/{id}/governance`; a file that says `PERMITTED` is refused with 400, and
  so is any entry whose own address is outside its allowed hosts or paths. One bad entry refuses the whole file.
- **Repeating it.** The import is idempotent on the jurisdiction and address: a source the organisation already
  monitors is left exactly as it is, so repeating an import never undoes a review. The answer says how many sources were
  created and how many were already monitored, with the SHA-256 of the file.
- **Audit.** `RULE_SOURCES_IMPORTED` carries the registry name, the count created, the count already monitored and the
  file's SHA-256, so the file that was imported can be identified later; each source also has `RULE_SOURCE_CREATED`.
- **Before a source is permitted.** DOM-1 (the licensure expert) confirms each address and the page to read, the monitoring
  contact URL is set, and the terms and robots.txt of each host are read; the entries record the finding of 2026-11-28, which
  DOM-1 confirms. The owner approved public fetches on 2026-11-28 (D-720); the first fetches were made on a local `LIVE`
  organisation (RG-3b).

Utah sources are read by profiles chosen by their address (D-577): the page's navigation, footers and timestamps are not
part of the text that is compared, so a footer that changes is not a change of the rule. Dates the text states
("Effective 7/1/2026", a Notice of Effective Date) are kept beside the observation as proposals, each with its exact
quote, and appear in the rule version's `datesProposed`. A reviewer records the status and dates, with their basis,
through `POST /api/v1/rule-versions/{id}/status`; nothing is applied by the monitor. The day a proposed rule's own form says it
MAY become effective is kept as `ANTICIPATED_EFFECTIVE`, shown as "Agency's anticipated date (not an effective date)": it has no
`datesBasis` to pre-fill, and recording it as the effective date is refused with 409 unless a notice of effective date
observed for the version states that day as effective (LAW-1, D-800). A version recorded as proposed whose publication is 120 or
more days old, with no notice of effective date among its observations, carries `attention`, "Check for a notice of effective
date or lapse (R15-4-5a)", worked out on every read and never stored (D-801).
### Assessing an exported program

An export names no target state (D-599, D-654), so a program it brings in cannot be assessed until an administrator adds
one for each state whose rules it is measured against: `POST /api/v1/programs/{id}/jurisdictions` with
`{"jurisdiction": "UT"}`. It works for any program, answers 201 with the program, 409 when the state is already a target and
404 for a code that is not a known state, and is audited as `PROGRAM_JURISDICTION_ADDED`. States are only added: taking one away
would need a versioned membership, and a determination signed for it names it. An assessment also needs a rule in force for each
state, as for any program (Setup, rule versions).

What the institution withdraws (`deletedIds`, see "The manifest") is read by every assessment started afterwards, and by the
pathway and coverage views (AC-2b, D-655 to D-659). Nothing is deleted: the record keeps its versions and documents, the program,
course and document views show `withdrawn: { exportId, at }`, and what was assessed or signed before is unchanged.

| Withdrawn | What a new assessment does |
|---|---|
| A program | Is refused with 409, "Withdrawn by export <id> on <date>". Its earlier assessments and signed determinations stay |
| A document | Its pages are not offered to the model and not found by the reviewer's search; the pages stay stored |
| A course | It is on no graduation path. A quote from its documents is never EVIDENCE_FOUND: it is AMBIGUOUS, "Cites COUN 650, withdrawn by export <id>", with the quote kept for a person. If a group that lost it can no longer be satisfied by the courses that remain, every other course's evidence is AMBIGUOUS as well, until a person records the group again |
| A re-run of a change | Does not carry a finding whose document or course was withdrawn since: it becomes AMBIGUOUS with the reason, keeps its quote, and needs a new decision |
| A pathway group | It is retired by the export (`PATHWAY_GROUP_RETIRED`, reason "Withdrawn by the academic export <id>"), and stays on record |

A withdrawal is not undone: a record that comes back needs a new id in the export, and a person records the group that now
describes the program.

## Proposing academic facts from a catalog

A degree plan or a handbook that follows a modern catalog (a program page with a requirements table, "choose n of" blocks,
credit columns) can be read for the facts the pathway model needs, instead of typing them in (AC-3, D-606 to D-615). The reader
is deterministic: no model and no arithmetic, and it is not connected to any university site. It reads only a document that
is already stored, so a person uploads the page, or an academic export brings it in (HTML is accepted from an export only).

1. Store the catalog page as a `DEGREE_PLAN` or a `HANDBOOK` document of the program and wait until its text has been read.
2. `POST /api/v1/programs/{id}/catalog-documents/{documentId}/propose` (administrator or reviewer) answers 202 with a job. The
   job stores proposals and audits `ACADEMIC_FACTS_PROPOSED` with how many it stored and how many it dropped. Asking again for
   the same document stores nothing new.
3. `GET /api/v1/programs/{id}/proposals` lists them, each with its kind, the parsed fact, the exact quote with its page and
   offsets, the reader's label (`parserVersion`) and, once decided, the decision and what it made.
4. `POST /api/v1/proposals/{id}/decision` with `{"decision": "ACCEPTED"}` or `{"decision": "REJECTED", "reason": "..."}`
   (administrator or reviewer; a rejection needs a reason; a proposal is decided once). Nothing changes in the program until a
   person accepts.

What the reader proposes, and what accepting does:

| Kind | Read from | Accepting |
|---|---|---|
| `REQUIRED_COURSE` | a row of code, title and credits under a heading that starts "Required" or "Core" | creates the course (required, in the "Required courses" group) with the credits stated |
| `CHOICE_GROUP` | a heading such as "Choose 2 of the following" or "Choose at least 6 credits from the following", or a name with its hours ("Assessment and Measurement (6 Hours Required)"), and the course rows under it | creates the members that do not exist yet (not required) and the group, citing the quote |
| `PROGRAM_TOTAL_CREDITS`, `PRACTICUM_HOURS`, `INTERNSHIP_HOURS` | a sentence that states one number ("Total credits: 60", "Practicum: 100 hours", "a 600 clock hour internship") | records a program fact through the facts service, which verifies the quote again |
| `COURSE_DESCRIPTION` | the paragraph under a course heading | nothing is created; the accepted description counts as evidence in the manifest |

What it deliberately does not read: a list of courses that runs to the end of its page or that a line other than a heading
interrupts (a title that wraps), because it would offer a part of the list as the list; hours that cover the practicum and the
internship together ("800 hours Practicum & Internship"); a table of semesters ("Year 1 Fall") whose rows are not under a
required or choose heading (AC-3b, D-726 to D-729); a credits number that only ends a title ("Research Methods 3" has no credits; "3 credits",
"(3)" or a cell of its own do), a row under no required or choose heading, a range of hours or of total credits, and "3 credit
hours of practicum" (credits, not hours). A credits range on a course ("3-4") is kept as a range; accepting such a course
creates it with its credits **not recorded**, because choosing a number would be arithmetic the product does not do. The catalog
does not say whether credits are semester or quarter credits, so the person says (`"creditUnit": "QUARTER"` in the decision;
the default is `SEMESTER`, as for a course added by hand).

An acceptance that conflicts with what the program already records is refused with 409, names the conflict and changes nothing:
a course of the same code with other credits (or with credits not recorded), a program fact with another value, a member
course with other credits, or a group that already holds exactly the same courses. Nothing is overwritten (product rule 5); a
person adds a new course version or a new fact by the usual calls if the catalog is right. A proposal that says what the
program already says is accepted without writing anything (`MATCHED`).

`GET /api/v1/programs/{id}/evidence-manifest` lists what the stored documents and accepted facts do **not** yet supply for the
approved rules in force in the program's target states: no document naming the catalog year, no total credits, practicum hours
or internship hours recorded, no handbook that mentions supervision, no syllabus or accepted description for a required course,
courses with credits not recorded, and graduation groups without a recorded minimum. Each entry names the requirements it
blocks. It is computed on every request, stored nowhere, and states no verdict about the program. A state with no approved rule in
force is listed under `jurisdictionsWithoutRule`, and the manifest says nothing for it.

Whether a real university's pages can be read this way was measured once, on the University of Utah's public clinical mental
health counseling pages (AC-3b, `docs/real-data/AC-3b-utah-catalog.md`): the reader proposes the program's total credits, the
groups of courses with their hours and one course description, and cannot supply per-course credits, separate practicum and
internship hours or the courses' descriptions without one request per course. Every test uses invented pages (each opens with
"SYNTHETIC FIXTURE: not the text of any university catalog").

## Run from the extracted jar

DNS pinning of fetched rule pages (SEC-14) needs the JVM to load a resolver from the application's own classes, which it does only when
the service is started from the extracted jar, as the image does, and not from the Spring Boot executable jar run directly:

```
java -Djarmode=tools -jar lexvay-backend-<version>.jar extract --destination extracted --application-filename app.jar
java -jar extracted/app.jar
```

Started the other way, the service still runs, but fetching a rule source is refused with "DNS pinning is not active; run from
the extracted layers", the rule source scheduler does not start when monitoring is on, and `/actuator/health` on the management port
shows `dnsPinning` DOWN. The log says `DNS pinning is active` when it is in force. `make e2e`, `make eval` and `make smoke` run it this way.

## Job deadlines

One thread claims and runs the jobs of every organisation, so a job that does not come back would hold all of them. The runner
gives each job a deadline by type (SEC-14, `lexvay.jobs.deadline` in `application.yml`): 5 minutes for a rule source check, 10 for
proposing facts from a catalog, 15 for a report, 20 for extracting requirements, 30 for an ingest, an academic sync, an evidence
package and any type not listed, 60 for an assessment and a rerun. A job still running at its deadline is interrupted and fails
for good, once: its reason ("The job ran longer than N minutes, the deadline of X jobs, and was stopped") is on the job, in the
audit trail as `JOB_FAILED`, and the record it worked on is marked failed. What it had written is rolled back, and the next
job starts at once. The abandoned thread is a daemon that ends when the work it was in does; a handler that never looks at its
interrupt keeps its database connection until then, so a deadline that fires often is a bug to fix, not a setting to raise. To
change one, set `lexvay.jobs.deadline.by-type.<TYPE>` (or `lexvay.jobs.deadline.fallback`) in a configuration file or as an
environment variable such as `LEXVAY_JOBS_DEADLINE_BY_TYPE_CHECK_RULE_SOURCE=10m`; a type with a legitimate longer run needs the
value raised here, not code changed.

## Health

| Where | Path | Use |
|---|---|---|
| main port, public | `/livez` | liveness probe |
| main port, public | `/readyz` | readiness probe and the image `HEALTHCHECK`; includes the database |
| management port | `/actuator/health` | full report |

Spring Boot serves every actuator endpoint on the management port when one is set, so `/actuator/health` is not on
the main port; `/livez` and `/readyz` are Boot's additional probe paths for exactly this case.

## Observe

### Request ids

Every response carries `X-Request-Id`. A client may send its own (8 to 64 letters, digits and hyphens); anything
else is replaced by a UUID. Every problem detail has a `requestId` property with the same value. Give that value
to whoever reads the logs.

### Logs

Under profile `prod` (the image default) logs are one JSON object per line in the Elastic Common Schema, written to
standard output. Locally logs stay human readable, with `[requestId]` or `[jobId]` in the pattern. The logging
context carries `requestId`, `tenantId`, `userId` (web requests) and `tenantId`, `jobId` (background jobs). An access
line is written for each `/api/**` request that reached a handler: method, path, status, duration; never the query
string. Document text, quotes, rule text, prompts, model output and email addresses are never logged; a job's failure
message goes to the job row, not the log.

A real line from `make smoke`:

```
{"@timestamp":"2026-11-27T00:48:28.003642343Z","log":{"level":"INFO","logger":"lexvay.access"},"process":{"pid":1,"thread":{"name":"http-nio-8080-exec-3"}},"service":{"name":"lexvay","version":"0.1.0-SNAPSHOT"},"message":"GET /api/v1/unknown 404 0 ms","tenantId":"01502ab8-2abd-4a4c-8f1c-37d18e8a4312","userId":"fc365bb2-6991-4842-9318-9a31cad84322","requestId":"smoke-unknown-0001","ecs":{"version":"8.11"}}
```

### Metrics

`GET http://<host>:8090/actuator/prometheus`, no sign-in. Anything else on that port requires a session, so it serves
nothing. JVM, Tomcat and HikariCP meters come from Spring Boot; Lexvay's are:

| Meter (Prometheus name) | Tags | Meaning |
|---|---|---|
| `lexvay.llm.calls` (`lexvay_llm_calls_total`) | `purpose`, `model`, `outcome` = success, refused, error | model calls |
| `lexvay.llm.tokens` (`lexvay_llm_tokens_total`) | `direction` = input, output | tokens as reported by the provider |
| `lexvay.llm.duration` (`lexvay_llm_duration_seconds_*`) | `purpose` | wall time of a model call |
| `lexvay.job.duration` (`lexvay_job_duration_seconds_*`) | `type`, `outcome` = done, retried, failed | one job attempt |
| `lexvay.job.queue.depth` (`lexvay_job_queue_depth`) | none | queued jobs, all tenants (one indexed count at scrape time) |
| `lexvay.quote.verification` (`lexvay_quote_verification_total`) | `result` = verified, rejected | model quotes checked against page text |
| `lexvay.mapping.finding` (`lexvay_mapping_finding_total`) | `finding`, `method` | mappings stored |

Tag values come from small closed sets; there are no ids, no text. Useful alerts: `lexvay_job_queue_depth` growing
while `lexvay_job_duration_seconds_count{outcome="done"}` is flat (workers stuck), a rising
`lexvay_llm_calls_total{outcome="error"}` or `refused`, and a rising share of `result="rejected"` quotes (the model
is proposing quotes that are not on the page, which the product already discards).

From `make smoke` after one assessment run on the container's unscripted fake model (every call fails, which shows the
error paths):

```
lexvay_job_duration_seconds_count{outcome="failed",type="RUN_ASSESSMENT"} 1
lexvay_job_duration_seconds_count{outcome="retried",type="RUN_ASSESSMENT"} 2
lexvay_job_queue_depth 0.0
lexvay_llm_calls_total{model="fake-llm",outcome="error",purpose="MATCH_EVIDENCE"} 3.0
lexvay_llm_duration_seconds_count{purpose="MATCH_EVIDENCE"} 3
```

### Cost of one assessment

`GET /api/v1/assessments/{id}/usage` (any signed-in user of the tenant; another tenant's id is a 404). With prices
set (`fake-llm=2.00:10.00` here), for the seeded Northfield assessment:

```
{"assessmentId":"9a3e5aef-0a0f-4c15-a8b0-b32b14703993","model":"fake-llm","calls":31,"inputTokens":49362,"outputTokens":2618,"modelTimeMs":0,"wallTimeMs":150,"estimatedCostUsd":0.124904,"prices":{"inputPerMtok":2.00,"outputPerMtok":10.00},"byPurpose":[{"purpose":"MATCH_EVIDENCE","calls":31,"inputTokens":49362,"outputTokens":2618,"durationMs":0}]}
```

`estimatedCostUsd` is the tokens times the price of the assessment's model in `LEXVAY_LLM_RATES` (for this example `LEXVAY_LLM_RATES=fake-llm=2.00:10.00`), rounded up to a millionth of a dollar; it and `prices` are `null` when the model has no price. The evaluation report's cost line uses the same table. Requirement
extraction calls belong to a rule version, not an assessment, and are not included.

## Database roles and migrations

Three database roles, all created by `db/initdb/01-roles.sh` (docker compose and the tests run it; on RDS an administrator
runs it with the administrator secret, `database_admin_secret_arn`):

| Role | Logs in | What it is for |
|---|---|---|
| `lexvay_owner` | yes | Owns the schema and applies the migrations. Used only by the migration step. |
| `lexvay_app` | yes | What the service connects as. Cannot bypass row-level security, owns nothing, and cannot change what the triggers keep append-only (D-793). |
| `lexvay_definer` | no | Owns the SECURITY DEFINER functions that are the only cross-tenant doors (D-794, D-795). The owner role is a member of it, so that migrations can hand functions over. |

**Migrations are a step, not a start-up side effect.** The service only validates the schema when it starts (every migration
applied, none missing or changed; a database that is ahead of the jar is accepted, so a rollback to the previous image
starts). The step is the same image with one argument:

| Where | Command |
|---|---|
| Local, development | `make db-migrate` (`make dev`, `make dev-backend` and `make seed` run it first) |
| Local, isolated stacks | `make e2e`, `make eval` run `java -jar backend/target/lexvay-backend-*.jar migrate` after the build |
| docker compose | the `migrate` service of the `app` profile; `app` waits for it to complete |
| AWS | the `migrate` ECS task definition (`migrate_task_definition_arn`): `aws ecs run-task --cluster <ecs_cluster_name> --launch-type FARGATE --task-definition <migrate_task_definition_arn> --network-configuration ...` in the private subnets with the backend security group, and wait for exit code 0 **before** deploying a new image |

`java -jar app.jar migrate` reads `LEXVAY_DB_URL`, `LEXVAY_DB_OWNER_USER`, `LEXVAY_DB_OWNER_PASSWORD` and `LEXVAY_DB_APP_USER`
(the migrations that grant or revoke privileges receive the application role's name as the Flyway placeholder `app_role`),
prints how many migrations it applied and exits; any failure is a non-zero exit. A rolling deployment runs old and new tasks
side by side, so a migration must work for the version before it (add before you use, remove after nothing uses it).

**A database created before SEC-5** has no `lexvay_definer`. V039 stops with a message that names the missing role. An
administrator creates it, with the three statements the script runs:

```
CREATE ROLE lexvay_definer NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
GRANT lexvay_definer TO lexvay_owner;
GRANT USAGE ON SCHEMA public TO lexvay_definer;
```

and runs the migration step again. A local development volume may simply be recreated (`make db-down`, then remove the
volume, then `make db-up`).

**The service's role and the append-only tables.** `lexvay_app` has no UPDATE, DELETE or TRUNCATE on any table that has a
`forbid_change()` or `restrict_update_to_columns()` trigger, and UPDATE only on the columns the second trigger allows; nor can
it change `flyway_schema_history`. The list is read from the catalogue by `seal_append_only_tables`, which every migration that
adds an immutable table calls again; `Rule5_AppendOnlyPrivilegesTest` fails when one forgets. A database administrator who
must correct a row does it as the owner, and the trigger still refuses unless it is dropped for the statement (and that is an
audited, deliberate act outside the service).

## Deploy on AWS (Terraform)

`infra/` holds the whole stack. `make infra-validate` formats, validates and tests it offline; nothing in the
repository plans or applies it, and the applying credentials never live here.

The service and the migration are two ECS task definitions of the same image (SEC-5, D-796). The service's task receives the
application role's password only; the `migrate` task receives the schema owner's password, from a secret of its own
(`database_owner_secret_arn`) under the admin KMS key, which also protects the RDS administrator's secret. The service's roles
cannot decrypt under that key: no policy of theirs names it, and its key policy denies them. Create the three database roles
(above) with the passwords of the two secrets, run the migration task, then start the service.

### Terraform state

State holds the generated database passwords and the origin-verify secret, so it lives in an S3 bucket that this
stack does not manage (the stack cannot create the place that stores its own state). Create it once per account, before
the first `init`, with the AWS CLI (placeholders in angle brackets):

```
aws kms create-key --description "lexvay terraform state"          # note the KeyId, then:
aws kms enable-key-rotation --key-id <state-key-id>
aws s3api create-bucket --bucket <state-bucket> --region <region> \
  --create-bucket-configuration LocationConstraint=<region>        # omit the last line in us-east-1
aws s3api put-bucket-versioning --bucket <state-bucket> --versioning-configuration Status=Enabled
aws s3api put-bucket-encryption --bucket <state-bucket> --server-side-encryption-configuration \
  '{"Rules":[{"ApplyServerSideEncryptionByDefault":{"SSEAlgorithm":"aws:kms","KMSMasterKeyID":"<state-key-arn>"},"BucketKeyEnabled":true}]}'
aws s3api put-public-access-block --bucket <state-bucket> --public-access-block-configuration \
  BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
aws s3api put-bucket-policy --bucket <state-bucket> --policy file://state-bucket-policy.json
```

`state-bucket-policy.json` denies every request that does not use TLS:

```
{"Version":"2012-10-17","Statement":[{"Sid":"TlsOnly","Effect":"Deny","Principal":"*","Action":"s3:*",
 "Resource":["arn:aws:s3:::<state-bucket>","arn:aws:s3:::<state-bucket>/*"],
 "Condition":{"Bool":{"aws:SecureTransport":"false"}}}]}
```

Then give the people and the pipeline that run Terraform read and write on the bucket's `*.tfstate` and `*.tflock`
objects and use of the key, and nothing else. Locking is the backend's own lock file (`use_lockfile = true`, an object
next to the state), so there is no DynamoDB table. Copy `infra/backend.hcl.example` to `infra/backend.hcl` (ignored by
git), replace every value, and run `terraform -chdir=infra init -backend-config=backend.hcl`. `make infra-validate`
keeps `init -backend=false`, so it needs no bucket.

### Web ACL

CloudFront is protected by a web ACL (`infra/waf.tf`) that exists in us-east-1, whatever region the rest of the stack
uses, so the stack declares a second AWS provider for it. Rules run in this order: the AWS IP reputation list, the
known-bad-inputs set, the common rule set (its body-size rule only counts, because uploads are up to 25 MB and the
application enforces that limit), and a rate limit that blocks an address after `waf_login_rate_limit` (default 300)
requests in 5 minutes to `/api/v1/auth/`. The limit complements the password-hashing gate in the application and does
not replace it. Blocked and counted requests are in the CloudWatch metrics of the ACL; every request is logged to the
us-east-1 log group `aws-waf-logs-<project>-<environment>` for `log_retention_days`, with the `authorization` and
`cookie` headers redacted. That log group uses CloudWatch's default encryption, because a key in another region cannot
protect it.

### Network logs and egress

Every connection in the VPC is recorded by a flow log (accepted and rejected, `ALL`) into a log group encrypted with the
data key; the key policy lets CloudWatch Logs use the key for that log group only.

The private subnets, which hold the backend and the database, have a network ACL. Outbound: the VPC's own range is
allowed first, then `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` and `100.64.0.0/10` are denied, then everything
else is allowed. Inbound: the VPC range, and TCP 1024 to 65535 from anywhere for replies to the model API and registry
calls (a network ACL is stateless). This closes the DNS-rebinding window left by the SSRF guard on source fetches:
the guard resolves a host before connecting and the HTTP client resolves it again, so a short-lived answer could point
a fetch at an internal address, and the network now refuses it. Link-local addresses (`169.254.0.0/16`, including the
metadata service and the ECS credentials endpoint at `169.254.170.2` that the task needs) never pass through a network
ACL, so this control cannot block them; the application's `SsrfGuard` remains the control for those.

## Stop

`docker stop` (SIGTERM) starts a graceful shutdown: the server stops accepting connections and lets open requests
finish; the job poller claims no further job and the running one completes; then the scheduler and the database pool
close, all within `LEXVAY_SHUTDOWN_GRACE`. Give the container a stop timeout longer than that (compose uses 40 s). A job
that is still running when the grace period ends is claimed again by another instance after ten minutes
(`JobRepository.claim`); each requirement is committed on its own (D-052), so the run continues where it stopped.
