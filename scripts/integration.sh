#!/usr/bin/env bash
# Run against isolated Compose volumes. Preserve user databases and reports.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
work=$(mktemp -d "$PWD/build/integration.XXXXXX")
export COMPOSE_PROJECT_NAME="ledgercheck$(date +%s)$$"
export REPORT_DIR="$work"
cleanup() { docker compose down --volumes --remove-orphans; }
trap cleanup EXIT
docker compose build ledger
docker compose up -d --wait mongo
run() { docker compose run --rm --no-deps -T ledger "$@"; }
run pipeline fixtures/corpus-a.jsonl submission/expected
run ingest fixtures/corpus-a.jsonl
run report submission/first
run ingest fixtures/corpus-a.jsonl
run report submission/replay
diff -r "$work/expected" "$work/first"
diff -r "$work/first" "$work/replay"
run backfill
run backfill
run check
# Change one field without changing the number of rows in the isolated test copy.
docker compose exec -T mongo mongosh --quiet ledger_legacy --eval '
const c = db.events;
const t = c.findOne();
if (!t) quit(2);
c.updateOne({_id:t._id}, {$set:{merchant:"INTEGRATION TEST CHANGE"}});'
if run check > "$work/changed.log" 2>&1; then
    echo "Checker missed the changed merchant" >&2
    exit 1
fi
grep -q 'merchant.*INTEGRATION TEST CHANGE' "$work/changed.log"
run benchmark | tee "$work/benchmark.txt"
python3 scripts/record_benchmark.py "$work/benchmark.txt"
echo "Verified persistent replay, migration and corruption detection. Measurements saved to README.md."
