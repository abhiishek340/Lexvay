#!/usr/bin/env bash
# Tests that an end-to-end run cannot silently test another checkout's code (make test-scripts). No Docker, no browser and
# no backend: it loads frontend/playwright.config.ts and starts Playwright against a port that is already taken.
# Needs Node and `npm ci` in frontend/, as the other suites do.
set -euo pipefail
cd "$(dirname "$0")/../.."

command -v node >/dev/null || { echo "e2e-isolation-test: node is not on PATH (nvm use 26)" >&2; exit 1; }
[ -d frontend/node_modules/@playwright/test ] || { echo "e2e-isolation-test: run 'cd frontend && npm ci' first" >&2; exit 1; }

WORK=$(mktemp -d)
SERVER_PID=""
cleanup() {
  if [ -n "$SERVER_PID" ]; then kill "$SERVER_PID" 2>/dev/null && wait "$SERVER_PID" 2>/dev/null || true; fi
  rm -rf "$WORK"
}
trap cleanup EXIT

FAILURES=0
check() { # check <description> <command...>
  local description="$1"; shift
  if "$@"; then echo "ok: $description"; else echo "FAIL: $description" >&2; FAILURES=$((FAILURES + 1)); fi
}

# web_server_setting <expression>: a value of the webServer block that frontend/playwright.config.ts resolves to.
web_server_setting() {
  ( cd frontend && NODE_NO_WARNINGS=1 node --input-type=module -e "
    const { default: config } = await import('./playwright.config.ts');
    console.log(String(config.webServer.$1));
  " )
}

echo "== the dev server never reuses a running server unless asked =="
check "reuseExistingServer is false by default" test "$(web_server_setting reuseExistingServer)" = "false"
check "LEXVAY_E2E_REUSE_SERVER=1 turns reuse on" test "$(LEXVAY_E2E_REUSE_SERVER=1 web_server_setting reuseExistingServer)" = "true"
check "any other value leaves reuse off" test "$(LEXVAY_E2E_REUSE_SERVER=true web_server_setting reuseExistingServer)" = "false"

echo "== the dev server never reads the persistent Angular build cache =="
check "the dev server runs with CI=1, which the Angular CLI treats as a cache-free environment" test "$(web_server_setting env.CI)" = "1"

echo "== a server left on the slot's web port fails the run fast =="
# A plain HTTP server on a free port stands in for a dev server left behind by an earlier run or another checkout.
node -e "
  const server = require('node:http').createServer((_, res) => res.end('leftover'));
  server.listen(0, '127.0.0.1', () => console.log(server.address().port));
" > "$WORK/port" &
SERVER_PID=$!
for _ in $(seq 1 50); do [ -s "$WORK/port" ] && break; sleep 0.1; done
PORT=$(cat "$WORK/port")
SPEC=$(cd frontend && ls e2e/*.spec.ts | head -1)
set +e
( cd frontend && LEXVAY_E2E_WEB_PORT="$PORT" npx playwright test --project=suite "$SPEC" ) > "$WORK/playwright.log" 2>&1
STATUS=$?
set -e
check "Playwright exits non-zero" test "$STATUS" -ne 0
check "it says the port is already used" grep -q "is already used" "$WORK/playwright.log"
check "no test ran against the leftover server" bash -c "! grep -q ' passed' '$WORK/playwright.log'"

if [ "$FAILURES" -gt 0 ]; then echo "e2e-isolation-test: $FAILURES check(s) failed" >&2; cat "$WORK/playwright.log" >&2; exit 1; fi
echo "e2e-isolation-test: all checks passed"
