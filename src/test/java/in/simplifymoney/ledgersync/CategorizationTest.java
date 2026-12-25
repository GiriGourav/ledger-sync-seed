package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.ingest.TransactionCategorizer;
import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.report.Reports;
import in.simplifymoney.ledgersync.store.InMemoryLedgerStore;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CategorizationTest {
    @Test
    void classifiesInclusiveMicroBoundaryAndNeverMicroCredits() {
        assertEquals(Category.MICRO, category("100.00", "UPI/SHOP", Direction.DEBIT));
        assertEquals(Category.MICRO, category("0.50", "UPI MANDATE VERIFY", Direction.DEBIT));
        assertEquals(Category.SPEND, category("100.01", "UPI/SHOP", Direction.DEBIT));
        assertEquals(Category.SPEND, category("99.00", "SHOP", Direction.DEBIT));
        assertEquals(Category.INCOME, category("10.00", "UPI/P2P/REFUND", Direction.CREDIT));
    }

    @Test
    void transferRequiresMutuallyUniqueOppositeLegOnAnotherAccount() {
        var debit = txn("1234", "09:00", Direction.DEBIT, "5000.00", "IMPS/P2A/NAME", "debit");
        var credit = txn("5678", "09:02", Direction.CREDIT, "5000.00", "IMPS/P2A/NAME", "credit");
        assertEquals(Category.SPEND, TransactionCategorizer.classify(List.of(debit)).get(0).category());
        assertTrue(TransactionCategorizer.classify(List.of(debit, credit)).stream()
                .allMatch(t -> t.category() == Category.TRANSFER));

        var extra = txn("9012", "09:01", Direction.CREDIT, "5000.00", "IMPS/P2A/NAME", "extra");
        assertTrue(TransactionCategorizer.classify(List.of(debit, credit, extra)).stream()
                .noneMatch(t -> t.category() == Category.TRANSFER));

        var late = txn("5678", "09:20", Direction.CREDIT, "5000.00", "IMPS/P2A/NAME", "late");
        assertTrue(TransactionCategorizer.classify(List.of(debit, late)).stream()
                .noneMatch(t -> t.category() == Category.TRANSFER));

        var sameAccount = txn("1234", "09:02", Direction.CREDIT, "5000.00", "IMPS/P2A/NAME", "same");
        assertTrue(TransactionCategorizer.classify(List.of(debit, sameAccount)).stream()
                .noneMatch(t -> t.category() == Category.TRANSFER));

        assertEquals(Category.INCOME, category("18000.00", "NEFT INWARD SELF", Direction.CREDIT));
    }

    @Test
    void corpusSummaryMatchesObservedDataWithoutInventingMissingDebit() throws Exception {
        var store = new InMemoryLedgerStore();
        new IngestService(new Parsers(), store).ingestFile(Path.of("fixtures/corpus-a.jsonl"));
        Map<?, ?> accounts = (Map<?, ?>) Reports.summary(store.all()).get("accounts");
        assertEquals(Map.of("spend","79568.38","income","101340.83","micro_count",52,
                "micro_total","2357.51","transferred_out","25000.00","transferred_in","6000.00"),
                accounts.get("4821"));
        assertEquals(Map.of("spend","39058.11","income","41450.33","micro_count",45,
                "micro_total","2086.34","transferred_out","6000.00","transferred_in","25000.00"),
                accounts.get("9075"));
        assertEquals("23941.15", ((Map<?, ?>) accounts.get("3310")).get("spend"));
        assertEquals(10L, store.all().stream().filter(t -> t.category() == Category.TRANSFER).count());
    }

    private static Category category(String amount, String merchant, Direction dir) {
        return TransactionCategorizer.classify(List.of(
                txn("1234", "09:00", dir, amount, merchant, "msg"))).get(0).category();
    }

    private static NormalizedTxn txn(String account, String time, Direction dir,
                                     String amount, String merchant, String id) {
        return new NormalizedTxn(account, OffsetDateTime.parse("2026-12-01T" + time + ":00+05:30"),
                dir, new BigDecimal(amount), dir == Direction.DEBIT ? Category.SPEND : Category.INCOME,
                merchant, List.of(id));
    }
}
