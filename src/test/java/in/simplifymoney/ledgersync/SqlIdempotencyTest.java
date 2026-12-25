package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.model.LedgerTransactions;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.store.SqlLedgerStore;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SqlIdempotencyTest {
    @TempDir Path tmp;

    @Test
    void replayPersistsOneRowPerNewTransactionAcrossConnections() throws Exception {
        Path db = tmp.resolve("ledger");
        Path corpus = Path.of("fixtures/corpus-a.jsonl");
        long rawRowsAfter;
        try (var sql = new SqlLedgerStore(db)) {
            sql.migrate(Path.of("db/migration"));
            long legacy = sql.count();
            // Existing SQL is intentionally dirty until backfill.
            assertTrue(legacy > LedgerTransactions.unique(sql.all()).size());
            assertEquals(256, new IngestService(new Parsers(), sql).ingestFile(corpus).transactionsWritten());
            rawRowsAfter = sql.count();
            assertEquals(legacy + 256, rawRowsAfter);
        }
        try (var sql = new SqlLedgerStore(db)) {
            assertEquals(0, new IngestService(new Parsers(), sql).ingestFile(corpus).transactionsWritten());
            assertEquals(rawRowsAfter, sql.count());
        }
    }
}
