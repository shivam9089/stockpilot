#!/usr/bin/env bash
# Runs docs/perf/k6-load.js against a fresh copy of a baseline database, so runs are comparable:
# every run adds thousands of "today" orders, which would make the next run's reports heavier.
#
# One-time baseline (local only):
#   seed (--app.seed.reset=true) → psql < docs/perf/scale-sales.sql
#   → update outbox_events set published_at = now() where published_at is null   (no backlog to drain mid-run)
#   → create database stockpilot_base template stockpilot                          (API stopped)
#
# Usage: docs/perf/load-test.sh <label> [java args...]
#   env: DB_POOL_SIZE (default 10), CHECKOUT_RPS (150), DURATION_S (60), JAR (backend/target/backend-0.0.1-SNAPSHOT.jar)
# Output: docs/perf/results/<label>.txt (k6 summary). Needs Docker (compose services up) and Java 25.
set -euo pipefail
cd "$(dirname "$0")/../.."
label=${1:?label}; shift
jar=${JAR:-backend/target/backend-0.0.1-SNAPSHOT.jar}
java=${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}/bin/java
mkdir -p docs/perf/results

pkill -f "$jar" 2>/dev/null && sleep 4 || true
docker compose exec -T postgres psql -U stockpilot -d postgres -q \
  -c "drop database if exists stockpilot with (force)" -c "create database stockpilot template stockpilot_base"
docker compose exec -T redis redis-cli flushdb > /dev/null

DB_POOL_SIZE=${DB_POOL_SIZE:-10} "$java" -jar "$jar" "$@" > docs/perf/results/"$label".api.log 2>&1 &
api=$!
trap 'kill $api 2>/dev/null || true' EXIT
for _ in $(seq 1 90); do curl -sf localhost:8080/actuator/health > /dev/null && break; sleep 1; done
sleep 5

docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 -e CHECKOUT_RPS="${CHECKOUT_RPS:-150}" \
  -e DURATION_S="${DURATION_S:-60}" grafana/k6 run --quiet - < docs/perf/k6-load.js > docs/perf/results/"$label".txt 2>&1 || true
curl -s localhost:8080/actuator/prometheus | grep -E '^(stockpilot_reports_cache_total|stockpilot_api_errors_total|stockpilot_tx_retries)' \
  >> docs/perf/results/"$label".txt || true
echo "== $label (pool ${DB_POOL_SIZE:-10})"
grep -E "scenario:(checkout|dashboard|stock_list) \}|http_reqs\.|dropped|http_req_failed\.|stockpilot_" docs/perf/results/"$label".txt
