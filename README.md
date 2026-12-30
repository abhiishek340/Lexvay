# Lexvay

[![CI](https://github.com/abhiishek340/Lexvay/actions/workflows/ci.yml/badge.svg)](https://github.com/abhiishek340/Lexvay/actions/workflows/ci.yml)

Lexvay checks a university program's curriculum against state professional-licensing rules. It produces an
evidence record that qualified university staff review and sign.

**The software proposes; people decide.** Every finding is backed by a verbatim quote that code has verified
against the stored document. Numbers are checked by a rules engine, not a language model. A named reviewer
confirms each gap and a named signer signs each state determination, which is then locked to the exact rule and
course versions it used.

![Review screen: a requirement, its proposed finding, and the verified quote highlighted in the source syllabus](docs/screens/readme-review.png)

> All rule text, programs and people in this repository are fictional seed data. Nothing here is licensing guidance.

## Invariants

Nine product rules. Each one is enforced in code or in the database and held by named tests
(`backend/src/test/.../Rule<N>_*`; details in [docs/RULES.md](docs/RULES.md)).

| # | Rule | How it is enforced |
|---|---|---|
| 1 | The system never determines | Findings are only `EVIDENCE_FOUND`, `EVIDENCE_MISSING` or `AMBIGUOUS`. Only a person confirms a gap, and only a `SIGNER` signs |
| 2 | No evidence without a verified quote | `QuoteVerifier`: exact substring match against stored page text after whitespace normalisation, with no fuzzy matching. A failed quote becomes `EVIDENCE_MISSING` |
| 3 | The model never does arithmetic | Credits, hours and dates go through the rules engine, which records the calculation as the rationale |
| 4 | When unsure, `AMBIGUOUS` | A thin quote, a non-required course, a withdrawn course or a rule that is not in force downgrades the finding. A false `EVIDENCE_FOUND` is treated as the worst possible error |
| 5 | Nothing is overwritten | `forbid_change()` triggers, append-only events, new versions instead of edits |
| 6 | Signatures are locked | A determination stores its rule, course and pathway versions and a SHA-256 hash of them. Any later change reopens it |
| 7 | Tenants are isolated | PostgreSQL row-level security on every table, forced and fail-closed. The application role cannot bypass it |
| 8 | No student data | No student table or column, ever. An uploaded document that looks like student records is quarantined before it can be searched, sent to a model or packaged |
| 9 | Everything is audited | Every mutating endpoint is audited (checked by reflection over the route table). The trail is append-only and hash-chained per tenant |

## Architecture

One Spring Boot 4.1 service on Java 21 (blue), one database, one file store, one single-page app. There is no
message broker, no vector store and no second process to operate.

```mermaid
flowchart LR
    UI["Angular 22 SPA<br/>CDK · Aria · lx-* primitives"] -->|JSON| API["REST /api/v1<br/>session · CSRF · OIDC · rate limits"]
    EXT["Official rule sources<br/>academic exports"] --> JOBS["Job workers<br/>FOR UPDATE SKIP LOCKED"]
    JOBS --> CORE["PassageSearch (BM25)<br/>QuoteVerifier · Rules engine"]
    API --> DB[("PostgreSQL 18<br/>RLS · full-text search<br/>jobs · append-only triggers")]
    CORE --> DB
    CORE --> LLM["LlmClient<br/>Fake · Anthropic · local model"]
    JOBS --> FS[("FileStore<br/>local or S3")]

    classDef svc fill:#eef4ff,stroke:#2b68cf,color:#111
    class API,JOBS,CORE svc
```

- **Persistence.** Spring JDBC with hand-written SQL and Java records, and no ORM, so the triggers, row-level
  security and query plans stay visible. 36 Flyway migrations. The service connects as a role that is
  `NOSUPERUSER NOBYPASSRLS`; schema changes run under a separate owner role.
- **Background work.** A `job` table claimed with `FOR UPDATE SKIP LOCKED`. Every stage is idempotent, so a job
  that fails can be retried safely.
- **Model boundary.** `LlmClient` returns typed records validated against a bundled JSON schema, and every call
  is recorded. Paid providers sit behind a per-tenant spend gate (`DEMO` or `LIVE`). Tests only ever use the
  scripted `FakeLlmClient`.

## How a determination is made

```mermaid
flowchart LR
    IN["Approved requirements<br/>+ immutable pages"] --> Q{"Numeric?"}
    Q -->|yes| E["Rules engine"]
    Q -->|no| S["BM25 top 8<br/>model quotes"]
    S --> V{"Verbatim?"}
    V -->|no| M["MISSING"]
    V -->|yes| F["FOUND or<br/>AMBIGUOUS"]
    E --> H["Reviewer<br/>decides"]
    M --> H
    F --> H
    H --> G["Signer signs<br/>versions locked"]
    G -.->|change| H
```

A finding is `FOUND` only when the quote is strong and comes from a required course; otherwise it is `AMBIGUOUS`.
When a rule, course or pathway changes, signed determinations reopen, unchanged findings carry over and changed
ones go back to review.

## Capabilities

- **Evidence review.** Per-state review with an in-context document viewer that highlights the verified span.
  Evidence requests to faculty, a work queue, and a coverage matrix across states.
- **Signing and records.** A determination register, a report PDF and an evidence package. The package is one ZIP
  holding the cited original documents, quotes, the audit trail and a SHA-256 manifest, and can be checked without
  the application.
- **Change tracking.** A new rule or course version marks the affected findings stale and reopens signed
  determinations. On re-run, unchanged findings carry over and changed ones go back to review.
- **Legal time.** Rule versions carry legal status (proposed, in force, superseded, repealed and others) with cited
  dates. Status corrections are appended, never edited. A monitored source change never becomes law because a
  crawler saw it.
- **Sources.** A registry of official sources with allowed hosts, conditional GET, per-host throttling, robots
  handling and block-page detection. Academic catalogs arrive through a governed export (manifest, full and delta,
  tombstones) over a drop folder or read-only SFTP.
- **Academic pathways.** Catalog versions, credit ranges, choice groups and substitutions. A requirement is
  evaluated over every valid graduation path with three-valued logic.
- **Security.** Argon2id passwords or OIDC, CSRF on every mutation, rate limits, a strict CSP, request body
  limits, and safe file serving and CSV export. See [docs/SECURITY.md](docs/SECURITY.md).

## Quality bar

| What | Measure | Where it is enforced |
|---|---|---|
| Tests | 273 backend test classes (real PostgreSQL via Testcontainers), 70 frontend unit specs, 18 Playwright end-to-end specs with axe on every screen | `make test` |
| Read latency | p95 under 40 ms on every read endpoint, one transaction per request, no N+1 queries, index use checked | CI `perf` job; [docs/PERF.md](docs/PERF.md) |
| Retrieval | Recall@8 96.6 %, recall@3 93.1 %; 6 of 6 paraphrase gaps recovered with search terms | `make eval`; [docs/RETRIEVAL.md](docs/RETRIEVAL.md) |
| False assurance | Zero severe false assurance on a frozen holdout answer key, as a hard gate | `make eval-lab`, `make eval-holdout` |
| Accessibility | WCAG 2.1 AA, keyboard operable, light and dark themes, usable at 400 px wide | end-to-end suite |
| Infrastructure | Terraform validated, never applied | `make infra-validate` |

## Quick start

Requires Java 21, Node 26 (`frontend/.nvmrc`) and Docker with Compose v2 (Docker Desktop, OrbStack or Colima).
Maven is downloaded by `backend/mvnw`.

```sh
cp .env.example .env    # local defaults; every setting is a LEXVAY_* variable
docker compose up -d    # PostgreSQL 18.7 with the owner and application roles
make dev                # migrate, then backend on :8080 and frontend on :4200
make seed               # load the fictional demo tenant
```

Then sign in at http://localhost:4200 with the password in `LEXVAY_DEMO_PASSWORD` (default `lexvay-demo`).

| User | Role |
|---|---|
| `dana.whitfield@northfield.example` | Signer |
| `priya.raman@northfield.example` | Reviewer |
| `jordan.ellis@northfield.example` | Contributor |
| `admin@northfield.example` | Admin |

The demo tenant is *Northfield University*, with one counseling program, its syllabi and five fictional state rule
sets. A second tenant exists only for the isolation tests.

| Command | What it does |
|---|---|
| `make test` | Backend, frontend unit and end-to-end tests |
| `make e2e` | Playwright and axe against an isolated, freshly seeded stack (`LEXVAY_E2E_SLOT=n` shifts its ports) |
| `make perf` | Latency budget and index checks |
| `make eval` | Retrieval and finding evaluation with the scripted model |
| `make image && make smoke` | Production image and a smoke test against it |

## Repository

```
backend/    Spring Boot service: one package per domain (assessment, review, determination, change, rule, ...)
frontend/   Angular app: screens, shell, lx-* UI primitives, design tokens
seed/       fictional demo tenant: documents, rule sets, scripted model output
eval/       answer keys, holdout set, thresholds
infra/      Terraform for AWS (validated only)
docs/       plan, rules, security, operations, performance, retrieval, design
```

| Document | Covers |
|---|---|
| [docs/PLAN.md](docs/PLAN.md) | Architecture and cross-cutting designs |
| [docs/RULES.md](docs/RULES.md) | The nine rules and the tests that hold them |
| [docs/SECURITY.md](docs/SECURITY.md) | Controls on every request and every external input |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | Build, configure, run, the data mode and audit verification |
| [docs/DESIGN.md](docs/DESIGN.md) | Design system "Ledger" |
| [DECISIONS.md](DECISIONS.md) | Every decision the specification left open, with alternatives |
| [docs/ROADMAP.md](docs/ROADMAP.md) | Work items and their status |

## Status

The core workflow is built and tested end to end: documents, rules, assessment, review, signing, change
tracking, reports and evidence packages.

In progress:
- The UI is moving from PrimeNG to Angular CDK, Angular Aria and Lexvay's own primitives (LIB-0 to LIB-12).
- A read-only SharePoint connector is queued.
- The real-data track (one Utah counseling pathway) is waiting on review by a licensure expert.

## License

Licensed under the [Apache License, Version 2.0](LICENSE). Third-party dependencies keep their own licences; the
fictional seed data is part of this repository and is covered by the same licence.
