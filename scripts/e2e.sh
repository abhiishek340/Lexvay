#!/usr/bin/env bash
# Runs the Playwright end-to-end tests against an isolated, freshly seeded stack.
# Several checkouts can run at once: set LEXVAY_E2E_SLOT (0-9) to shift every port and the compose project.
#   slot 0: PostgreSQL :5433, backend :8081, Angular dev server :4300   (slot n adds n to each)
#   the backend's management port is :9091 plus the slot (8091+ would collide with slot 10+ backends)
# The development database (:5432) and servers (:8080, :4200) are never touched.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/lib/stack.sh
stack_init e2e
BACKEND_PORT=$((8081 + SLOT))
WEB_PORT=$((4300 + SLOT))
export LEXVAY_PORT="$BACKEND_PORT"
export LEXVAY_MANAGEMENT_PORT=$((9091 + SLOT))
export LEXVAY_E2E_BACKEND_PORT="$BACKEND_PORT"
export LEXVAY_E2E_WEB_PORT="$WEB_PORT"
export LEXVAY_LLM_PROVIDER=fake
# Nothing is fetched without a monitoring contact; this one is fictional and the e2e stack never reaches a real site.
export LEXVAY_MONITOR_CONTACT_URL=https://example.invalid/lexvay-contact
# The browser tests create rule versions; the seed's extraction scripts plus the e2e fixture's let extraction succeed for them.
export LEXVAY_LLM_FAKE_SCRIPTS=seed/fake-llm.yml,frontend/e2e/fixtures/fake-llm.e2e.yml
# Every browser test signs in from 127.0.0.1; the production login budget (10 per minute) would trip them.
export LEXVAY_RATELIMIT_LOGIN_PER_MINUTE=1000
export LEXVAY_DEMO_PASSWORD="${LEXVAY_DEMO_PASSWORD:-lexvay-demo}"
# The academic sources tests (UX-2) write the fictional sample export into a drop folder here; it goes with the stack.
export LEXVAY_ACADEMIC_DROP_ROOT="$LEXVAY_FILESTORE_PATH/academic-drop"
mkdir -p "$LEXVAY_ACADEMIC_DROP_ROOT"

stack_start_database
stack_package_backend
stack_migrate_database

echo "e2e: seeding demo tenants"
java -jar "$JAR" --spring.profiles.active=seed --lexvay.seed.dir=seed

echo "e2e: starting backend on :$BACKEND_PORT"
java -jar "$JAR" > "$LEXVAY_FILESTORE_PATH/backend.log" 2>&1 &
BACKEND_PID=$!
for i in $(seq 1 60); do
  if curl -sf "http://localhost:$BACKEND_PORT/readyz" >/dev/null; then break; fi
  sleep 1
  if [ "$i" = "60" ]; then echo "backend did not start"; tail -50 "$LEXVAY_FILESTORE_PATH/backend.log"; exit 1; fi
done
# The run must be the one a deployment is: with DNS pinning in force, which a jar run directly would not have.
stack_require_dns_pinning "$LEXVAY_FILESTORE_PATH/backend.log" || { tail -50 "$LEXVAY_FILESTORE_PATH/backend.log"; exit 1; }

echo "e2e: running Playwright"
# Playwright starts its own dev server on the slot's web port and refuses to reuse one (frontend/playwright.config.ts).
status=0
( cd frontend && npx playwright test ) || status=$?
if [ "$status" -ne 0 ]; then
  echo "e2e: Playwright failed (exit $status) for slot $SLOT; its dev server needs web port :$WEB_PORT, the backend is on :$BACKEND_PORT." >&2
  echo "e2e: if Playwright said that port is already used, another process owns it: see 'lsof -iTCP:$WEB_PORT -sTCP:LISTEN', stop it only if you started it, or pick another LEXVAY_E2E_SLOT." >&2
  echo "e2e: LEXVAY_E2E_REUSE_SERVER=1 reuses that server for debugging, but then the tests run that server's code, not this checkout's." >&2
  exit "$status"
fi
