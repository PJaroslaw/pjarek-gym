#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

scenario=${1:-all}
filter='*PlannerBenchmarkIntegrationTest'
expected=10
case "$scenario" in
  all) ;;
  pullups|beginner|advanced|mixed|split|combined|upperLower|sharedCore|sharedPull|fullBody)
    filter="$filter.$scenario"
    expected=1
    ;;
  *) echo 'Usage: bash scripts/benchmark-planner.sh [all|pullups|beginner|advanced|mixed|split|combined|upperLower|sharedCore|sharedPull|fullBody]' >&2; exit 2 ;;
esac

mkdir -p .gradle
exec 9>.gradle/planner-benchmark.lock
if ! flock -n 9; then
  echo 'A planner benchmark is already running in this checkout.' >&2
  exit 1
fi

export APP_AI_PROVIDER=ollama
export APP_AI_URL="${APP_AI_URL:-http://127.0.0.1:11434}"
export APP_AI_MODEL="${APP_AI_MODEL:-qwen3:4b-instruct}"
export APP_AI_TIMEOUT_SECONDS="${APP_AI_TIMEOUT_SECONDS:-240}"
export APP_AI_KEEP_ALIVE_MINUTES="${APP_AI_KEEP_ALIVE_MINUTES:-30}"
export RUN_PLANNER_BENCHMARK=true
log="benchmark-$(date -u +%Y%m%d-%H%M%S).log"
echo "Running $scenario with $APP_AI_MODEL and a ${APP_AI_TIMEOUT_SECONDS}s timeout per call and ${APP_AI_KEEP_ALIVE_MINUTES}m keep-alive. Full log in $log"

if ! ./gradlew --no-daemon --max-workers=2 integrationTest \
  --tests "$filter" --rerun --info --stacktrace --console=plain 2>&1 |
  tee "$log" | grep --line-buffered -E 'PLANNER |BUILD (SUCCESSFUL|FAILED)|NoSuchFileException|^> Task .* FAILED'; then
  echo "Benchmark or build failed. Check $log for details." >&2
  exit 1
fi
if [[ $(grep -c 'PLANNER PASS ' "$log") != "$expected" ]]; then
  echo "Expected $expected passing case(s). Check $log for skipped or incomplete tests." >&2
  exit 1
fi
