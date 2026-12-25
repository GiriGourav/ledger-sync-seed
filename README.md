# Ledger Sync

Java 17 CLI for bank alerts. The [original specification](https://github.com/GiriGourav/ledger-sync-seed/blob/451d935a160cf307dcd1199d4236da3249e39d6a/README.md) is preserved in Git history.

## Quick start

From the repository root with Docker Compose v2, run the following command. The first build downloads the images, Gradle and Maven dependencies. It runs JUnit during the build, starts MongoDB, waits for its health check and ingests the supplied fixture. The CLI exits when ingestion finishes. MongoDB stays up.

```sh
docker compose up --build -d && docker compose wait ledger && docker compose run --rm ledger report submission
```

Check the ledger job with `docker compose logs ledger`. The host's `submission/` directory receives the ledger, summary and reconciliation JSON files. For a different corpus, place the JSONL file under fixtures and use a separate Compose project name to keep its volumes isolated. Use the same project name across all commands for that corpus.

```sh
docker compose -p sample run --build --rm ledger ingest fixtures/corpus-a.jsonl
docker compose -p sample run --rm ledger report submission
docker compose -p sample run --rm ledger backfill
docker compose -p sample run --rm ledger backfill
docker compose -p sample run --rm ledger check
docker compose -p sample run --rm ledger benchmark
docker compose -p sample down
```

The SQL migration snapshots the original legacy state in ledger_legacy. The CLI uses ledger_live for normal ingest and reporting. Legacy amounts and classifications are retained as stored, including the historical incident row. Repair of the old row would require validated original evidence. Replaying a corpus merges evidence, including newly uploaded copies, and reclassifies transfer pairs across batches.

### Offline path

With JDK 17 or 21 and Bash, run the following commands. The first command compiles the core with the JDK alone. The second creates fresh reports in memory with no database. The third reproduces the incident in a full Git clone with Python 3 available.

```sh
./verify.sh
java -cp build/selfcheck in.simplifymoney.ledgersync.App pipeline fixtures/corpus-a.jsonl submission
bash scripts/incident.sh
```

Run `./gradlew test` for JUnit, including the H2 replay test. The Docker build runs the same test task. Run `bash scripts/integration.sh` with Docker Compose, Bash, Python 3 and diff to compare offline and persistent reports, replay an import, resume backfill, check an altered document and measure all three queries. The script creates and removes a dedicated test project and updates the measurements below. It retains its local logs under build.

## What the evidence supports

The offline run read 522 uploads. It rejected 43 irrelevant messages and kept 479 source IDs across 256 transactions. The supplied checkpoint expects 257. One savings account has an unexplained net debit between consecutive bank quotes. This explains the count and spend discrepancy if one debit is missing. Its precise time and merchant are unknown. The other savings account matches all supplied totals. Credit card limits are excluded from balance reconciliation. See [decisions](docs/decision-log.md), [five-line incident note](incident/INC-2026-09-11-resolution.md) and [walkthrough](docs/walkthrough.md).

## MongoDB model and query measurements

One events document per bank event uses the normalized fingerprint as _id, Decimal128 for money, a local month key, epoch seconds for ordering and an array of source IDs. A compound index on account, month, time descending and _id supports monthly history. A unique multikey index on sources serves reverse lookups. One totals document per account stores four category sums keyed by account ID. A separate quotes collection stores balance observations by source ID.

A single CLI writer marks affected accounts dirty before changing events. At batch end it rebuilds those totals once per account. On open, unfinished refreshes are retried. Replaying an interrupted import fills any missing quotes. This design trades extra writes and batch refresh work for direct reads. The ingestion and audit paths load the ledger into memory. They require pagination and concurrency controls before use with large production workloads.

The benchmark creates a fresh test database, inserts 100,000 synthetic events for 100 accounts, builds the summaries and uses MongoDB executionStats on the same three indexed filters. The benchmark removes only its own randomly named database. The table below is populated by the integration script after a successful run.

<!-- benchmark-start -->
| Query | Documents examined | Returned |
|---|---:|---:|
| Account month | 90 | 90 |
| Category totals | 1 | 1 |
| Source message | 1 | 1 |
<!-- benchmark-end -->

## AI disclosure and limitations

ChatGPT assisted with implementation, source inspection, test cases, fixture analysis and documentation. One early AI-generated SQL test assumed that ingesting the corpus would simply add 256 physical rows to the old store. That assumption became incorrect when categorization started updating legacy rows. The old test was:

```java
assertEquals(legacy + 256, rawRowsAfter);
```

The revised test checks the logical transaction count after merging duplicate SQL rows, then verifies that replay leaves the physical count unchanged:

```java
assertEquals(uniqueLegacy + 256, LedgerTransactions.unique(sql.all()).size());
// After reopening the database and replaying the input
assertEquals(rawRowsAfter, sql.count());
```

This distinguishes changes in the number of physical legacy duplicates from a new logical transaction. The H2 test is pending execution.

The candidate should review this AI-assisted implementation and add their own example of an improvement they personally made before submitting. No personal authorship of the correction is claimed here.

The core Java pipeline, overlap/replay checks and a simulated migration failure were exercised offline. Full Gradle/JUnit, H2, the MongoDB driver, Compose and the 100,000-event measurements still require a connected build environment. Two payments with identical bank event fields in one minute may be indistinguishable. Transfer matching is heuristic. Unknown templates require review. Reconciliation only covers intervals bounded by reliable balance observations.
