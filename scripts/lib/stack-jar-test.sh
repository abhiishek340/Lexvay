#!/usr/bin/env bash
# Tests that the stack scripts run the backend the way the image does (make test-scripts): from the jar that `-Djarmode=tools
# extract` makes, so that the JVM finds the resolver that pins DNS (SEC-14, D-816), and that a run whose backend does not say
# pinning is active fails. No Docker, no Maven, no network: fake `mvnw` and `java` stand in, in a throwaway copy of the layout.
set -euo pipefail
cd "$(dirname "$0")/../.."
REPO=$(pwd)

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
FAILURES=0
check() { # check <description> <command...>
  local description="$1"; shift
  if "$@"; then echo "ok: $description"; else echo "FAIL: $description" >&2; FAILURES=$((FAILURES + 1)); fi
}

echo "== no script runs the executable jar directly =="
# Every `java -jar` of the stacks takes "$JAR", which stack_package_backend sets to the extracted jar; none names a jar of its own.
direct=$(grep -hn 'java .*-jar' scripts/e2e.sh scripts/eval.sh scripts/smoke.sh scripts/lib/stack.sh | grep -v -e '-jar "\$JAR"' -e 'jarmode=tools -jar "\$executable"' || true)
check "every java -jar in the stack scripts runs \$JAR or extracts the packaged jar" test -z "$direct"
check "the stack scripts extract the jar with jarmode=tools, as the Dockerfile does" grep -q 'Djarmode=tools -jar "\$executable" extract' scripts/lib/stack.sh
check "the Dockerfile extracts the jar and runs the extracted one" bash -c "grep -q 'Djarmode=tools' Dockerfile && grep -q 'java .* -jar /app/app.jar' Dockerfile"

echo "== stack_package_backend extracts the jar and runs that one =="
mkdir -p "$WORK/repo/backend" "$WORK/bin"
cat > "$WORK/repo/backend/mvnw" <<'EOF'
#!/bin/sh
mkdir -p target
: > target/lexvay-backend-1.0.jar
: > target/lexvay-backend-1.0.jar.original
EOF
chmod +x "$WORK/repo/backend/mvnw"
cat > "$WORK/bin/java" <<'EOF'
#!/bin/sh
echo "$@" >> "$FAKE_JAVA_LOG"
destination=""
while [ $# -gt 0 ]; do
  if [ "$1" = "--destination" ]; then destination="$2"; fi
  shift
done
mkdir -p "$destination/lib"
: > "$destination/app.jar"
EOF
chmod +x "$WORK/bin/java"
export FAKE_JAVA_LOG="$WORK/java.log"
export PATH="$WORK/bin:$PATH"
export LEXVAY_STACK_CONCURRENCY=0
mkdir -p "$WORK/repo/scripts/lib"
cp scripts/lib/stack.sh "$WORK/repo/scripts/lib/stack.sh"
(
  cd "$WORK/repo"
  source scripts/lib/stack.sh
  STACK_NAME=e2e
  SLOT=6
  STACK_EXTRACTED=""
  stack_package_backend > /dev/null
  echo "$JAR" > "$WORK/jar"
  echo "$STACK_EXTRACTED" > "$WORK/extracted"
)
check "JAR is the app.jar of the extracted directory" test "$(cat "$WORK/jar")" = "backend/target/extracted-e2e-6/app.jar"
check "the packaged jar, and not the .original, was extracted" grep -q -- '-Djarmode=tools -jar backend/target/lexvay-backend-1.0.jar extract --destination backend/target/extracted-e2e-6 --application-filename app.jar' "$WORK/java.log"
check "the extracted jar exists, with its lib directory beside it" test -f "$WORK/repo/backend/target/extracted-e2e-6/app.jar" -a -d "$WORK/repo/backend/target/extracted-e2e-6/lib"

echo "== a backend that does not log pinning fails the run =="
source scripts/lib/stack.sh
STACK_NAME=e2e
echo "2026-11-29 INFO com.lexvay.rule.source.DnsPinning : DNS pinning is active" > "$WORK/active.log"
echo "2026-11-29 ERROR com.lexvay.rule.source.DnsPinning : DNS pinning is not active; run from the extracted layers" > "$WORK/inactive.log"
: > "$WORK/empty.log"
check "a log that says pinning is active passes" stack_require_dns_pinning "$WORK/active.log"
check "a log that says it is not active fails" bash -c "! (source scripts/lib/stack.sh; STACK_NAME=e2e; stack_require_dns_pinning '$WORK/inactive.log') 2>/dev/null"
check "a log that says nothing fails" bash -c "! (source scripts/lib/stack.sh; STACK_NAME=e2e; stack_require_dns_pinning '$WORK/empty.log') 2>/dev/null"
check "the end-to-end run asks for it after the backend is up" grep -q 'stack_require_dns_pinning "\$LEXVAY_FILESTORE_PATH/backend.log"' scripts/e2e.sh

if [ "$FAILURES" -gt 0 ]; then echo "stack-jar-test: $FAILURES check(s) failed" >&2; exit 1; fi
echo "stack-jar-test: all checks passed"
