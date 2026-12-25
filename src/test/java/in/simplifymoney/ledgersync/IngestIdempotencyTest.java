package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.TransactionKey;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.store.InMemoryLedgerStore;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class IngestIdempotencyTest {
    private static final Path CORPUS = Path.of("fixtures/corpus-a.jsonl");

    @TempDir
    Path tmp;

    @Test
    void corpusCanBeReplayedWithoutChangingRowsOrEvidence() throws Exception {
        var store = new InMemoryLedgerStore();
        var ingest = new IngestService(new Parsers(), store);
        var first = ingest.ingestFile(CORPUS);
        var snapshot = store.all();
        assertEquals(522, first.messagesRead());
        assertEquals(256, first.transactionsWritten());
        assertEquals(43, first.messagesSkipped());
        assertEquals(256L, store.count());

        var evidence = new HashSet<String>();
        for (var txn : snapshot) {
            assertEquals(txn.sourceMessageIds().stream().sorted().distinct().toList(),
                    txn.sourceMessageIds());
            for (String id : txn.sourceMessageIds()) assertTrue(evidence.add(id));
        }
        assertEquals(479, evidence.size());
        assertEquals(0, ingest.ingestFile(CORPUS).transactionsWritten());
        assertEquals(snapshot, store.all());
    }

    @Test
    void overlappingOutOfOrderBatchesMatchSingleIngest() throws Exception {
        var all = Files.readAllLines(CORPUS);
        var tail = new ArrayList<>(all.subList(145, all.size()));
        Collections.reverse(tail);
        Path partA = tmp.resolve("first.jsonl");
        Path partB = tmp.resolve("overlap.jsonl");
        Files.write(partA, all.subList(0, 350));
        Files.write(partB, tail);

        var expected = new InMemoryLedgerStore();
        new IngestService(new Parsers(), expected).ingestFile(CORPUS);

        var actual = new InMemoryLedgerStore();
        var ingest = new IngestService(new Parsers(), actual);
        ingest.ingestFile(partB);
        ingest.ingestFile(partA);
        assertEquals(expected.all(), actual.all());
        assertEquals(0, ingest.ingestFile(partB).transactionsWritten());
    }

    @Test
    void duplicateEvidenceMergesButDifferentMerchantsRemainSeparate() {
        var store = new InMemoryLedgerStore();
        NormalizedTxn first = txn("2026-12-05T09:00:00+05:30", " SHOP ", "sms-upload");
        NormalizedTxn email = txn("2026-12-05T03:30:00Z", "shop", "email-upload");
        assertEquals(TransactionKey.of(first), TransactionKey.of(email));
        assertEquals(TransactionKey.of(first).stableId(), TransactionKey.of(email).stableId());
        store.save(first);
        store.save(email);
        store.save(first);
        assertEquals(1L, store.count());
        assertEquals(List.of("email-upload", "sms-upload"), store.all().get(0).sourceMessageIds());
        store.save(txn("2026-12-05T09:00:00+05:30", "OTHER SHOP", "separate"));
        store.save(txn("2026-12-05T09:01:00+05:30", "SHOP", "later"));
        assertEquals(3L, store.count());
    }

    @Test
    void sameUploadCannotBeAttachedToDifferentTransactions() {
        var store = new InMemoryLedgerStore();
        store.save(txn("2026-12-05T09:00:00+05:30", "SHOP", "upload-1"));
        assertThrows(IllegalArgumentException.class,
                () -> store.save(txn("2026-12-05T09:01:00+05:30", "SHOP", "upload-1")));
        assertEquals(1L, store.count());
    }

    private static NormalizedTxn txn(String at, String merchant, String source) {
        return new NormalizedTxn("1234", OffsetDateTime.parse(at), Direction.DEBIT,
                new BigDecimal("25.00"), Category.SPEND, merchant, List.of(source));
    }
}
