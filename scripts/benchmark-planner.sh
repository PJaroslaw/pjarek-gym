#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

mkdir -p .gradle
exec 9>.gradle/planner-benchmark.lock
if ! flock -n 9; then
  echo 'A planner benchmark is already running in this checkout.' >&2
  exit 1
fi

export APP_AI_PROVIDER=ollama
export APP_AI_URL="${APP_AI_URL:-http://127.0.0.1:11434}"
export APP_AI_MODEL="${APP_AI_MODEL:-qwen3:4b-instruct}"
export RUN_PLANNER_BENCHMARK=true
log="benchmark-$(date -u +%Y%m%d-%H%M%S).log"
echo "Running four planner cases with $APP_AI_MODEL. Full log in $log"

if ! ./gradlew --no-daemon --max-workers=2 integrationTest \
  --tests '*PlannerBenchmarkIntegrationTest' --rerun --info --stacktrace --console=plain 2>&1 |
  tee "$log" | grep --line-buffered -E 'PLANNER |BUILD (SUCCESSFUL|FAILED)|NoSuchFileException|^> Task .* FAILED'; then
  echo "Benchmark or build failed. Check $log for details." >&2
  exit 1
fi
if [[ $(grep -c 'PLANNER PASS ' "$log") != 4 ]]; then
  echo "Expected four passing cases. Check $log for skipped or incomplete tests." >&2
  exit 1
fi
