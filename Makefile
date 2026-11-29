SHELL := /bin/bash
.DEFAULT_GOAL := help

BACKEND := backend
FRONTEND := frontend

# Testcontainers looks for /var/run/docker.sock. Colima, OrbStack and Docker Desktop may expose the
# daemon elsewhere, so resolve the socket from the active Docker context when DOCKER_HOST is not set.
DOCKER_HOST ?= $(shell docker context inspect -f '{{(index .Endpoints "docker").Host}}' 2>/dev/null)
export DOCKER_HOST
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE ?= /var/run/docker.sock

.PHONY: help image smoke db-up db-down db-migrate dev dev-backend dev-frontend test backend-test frontend-test test-scripts e2e perf seed-pdfs seed eval eval-live eval-lab eval-holdout infra-validate

help: ## List targets
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-16s %s\n", $$1, $$2}'

image: ## Build the production image (API and single-page app in one) as lexvay:local
	docker build --build-arg LEXVAY_PRIMEUI_LICENSE="$(LEXVAY_PRIMEUI_LICENSE)" -t lexvay:local .

smoke: ## Build the image, run it with PostgreSQL, sign in through it and scrape its metrics (LEXVAY_E2E_SLOT shifts ports)
	scripts/smoke.sh

db-up: ## Start PostgreSQL with docker compose and wait until healthy
	docker compose up -d --wait

db-down: ## Stop PostgreSQL (data volume is kept)
	docker compose down

db-migrate: db-up ## Apply the migrations as the schema owner (the service itself only validates them)
	cd $(BACKEND) && ./mvnw -q spring-boot:run -Dspring-boot.run.arguments=migrate

dev: db-migrate ## Run backend (:8080) and frontend (:4200) together
	@trap 'kill 0' EXIT; \
	( cd $(BACKEND) && ./mvnw -q spring-boot:run ) & \
	( cd $(FRONTEND) && npm start ) & \
	wait

dev-backend: db-migrate ## Run only the backend
	cd $(BACKEND) && ./mvnw spring-boot:run

dev-frontend: ## Run only the frontend dev server
	cd $(FRONTEND) && npm start

test: backend-test frontend-test e2e ## Run every test suite (backend, frontend unit, end-to-end)

backend-test: ## Backend tests (Testcontainers needs a running Docker daemon)
	cd $(BACKEND) && ./mvnw verify

frontend-test: ## Frontend unit tests
	cd $(FRONTEND) && npm ci --no-audit --no-fund && npm test -- --watch=false

seed-pdfs: ## Regenerate the fictional PDFs in seed/pdf and eval/retrieval/pdf from their docs folders
	cd $(BACKEND) && ./mvnw -q compile org.codehaus.mojo:exec-maven-plugin:3.7.0:java -Dexec.mainClass=com.lexvay.seed.SeedPdfGenerator -Dexec.args="../seed/docs ../seed/pdf"
	cd $(BACKEND) && ./mvnw -q compile org.codehaus.mojo:exec-maven-plugin:3.7.0:java -Dexec.mainClass=com.lexvay.seed.SeedPdfGenerator -Dexec.args="../eval/retrieval/docs ../eval/retrieval/pdf"

seed: db-migrate ## Load the fictional demo tenants (Northfield University, Westbrook College) once
	cd $(BACKEND) && ./mvnw -q spring-boot:run -Dspring-boot.run.profiles=seed

PERF_MVN = ./mvnw test -Dgroups=perf -DexcludedGroups=none -Djacoco.skip=true

perf: ## Read-path latency benchmark, index-usage check and audit seal check (Testcontainers); fails when a read endpoint's p95 exceeds 40 ms. CI is the arbiter (docs/PERF.md)
	@status=0; \
	(cd $(BACKEND) && $(PERF_MVN) -Dtest=EndpointLatencyTest) || status=1; \
	(cd $(BACKEND) && $(PERF_MVN) -Dtest=IndexUsageTest) || status=1; \
	(cd $(BACKEND) && $(PERF_MVN) -Dtest=AuditSealPerfTest) || status=1; \
	exit $$status

test-scripts: ## Tests of the stack scripts' machine-wide semaphore, of scripts/eval-diff, of the end-to-end isolation settings and of the jar the stacks run (no Docker, under 40 s; needs frontend npm ci)
	scripts/lib/stack-lock-test.sh
	scripts/lib/eval-diff-test.sh
	scripts/lib/e2e-isolation-test.sh
	scripts/lib/stack-jar-test.sh

e2e: ## End-to-end tests (Playwright + axe) against an isolated seeded stack on ports 5433/8081/4300; at most LEXVAY_STACK_CONCURRENCY (default 2) stacks run on a machine at once
	scripts/e2e.sh

eval: ## Score the pipeline against eval/golden.yml with the scripted model (isolated database, slot ports, no network)
	scripts/eval.sh

eval-live: ## Same with a real model: LEXVAY_LLM_PROVIDER=openai-compatible (local server, no fee) or anthropic (needs ANTHROPIC_API_KEY and the spend gate)
	scripts/eval.sh --live

eval-lab: ## Score the dev answer keys in eval/keys, with Wilson intervals; LAB_FLAGS="--live --baseline" adds a real model and the generic baseline; reports in eval/reports/
	scripts/eval.sh --lab $(LAB_FLAGS)

eval-holdout: ## Score the frozen holdout keys after checking eval/holdout.lock; needs CONFIRM_HOLDOUT=1 (read once per decision, never during development)
	scripts/eval.sh --holdout $(LAB_FLAGS)

infra-validate: ## Terraform format check, validate and offline tests in infra/ (never plans or applies)
	terraform -chdir=infra fmt -check -recursive
	terraform -chdir=infra init -backend=false -input=false
	terraform -chdir=infra validate
	terraform -chdir=infra test
