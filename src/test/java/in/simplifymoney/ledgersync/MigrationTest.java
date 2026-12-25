package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.model.*;
import in.simplifymoney.ledgersync.report.Reports;
import in.simplifymoney.ledgersync.store.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.*;
import org.junit.jupiter.api.Test;

class MigrationTest {
    static final class Source implements LedgerStore {
        final List<NormalizedTxn> rows = new ArrayList<>();
        public void save(NormalizedTxn row) { rows.add(row); }
        public List<NormalizedTxn> all() { return List.copyOf(rows); }
        public long count() { return rows.size(); }
    }

    static final class Target implements LedgerStore, DocumentStore {
        final Map<TransactionKey, NormalizedTxn> rows = new LinkedHashMap<>();
        int failAt = 1;
        public void save(NormalizedTxn row) {
            if (rows.size() == failAt) throw new IllegalStateException("simulated interruption");
            rows.put(TransactionKey.of(row), row);
        }
        public List<NormalizedTxn> all() { return List.copyOf(rows.values()); }
        public long count() { return rows.size(); }
        public List<NormalizedTxn> forAccountMonth(String account, YearMonth month) {
            return all().stream().filter(t -> account.equals(t.accountLast4())
                    && month.equals(YearMonth.from(t.occurredAt())))
                    .sorted(LedgerTransactions.ORDER.reversed()).toList();
        }
        public Map<Category, BigDecimal> categoryTotals(String account) {
            return Reports.byCategory(all().stream().filter(t -> account.equals(t.accountLast4())).toList());
        }
        public Optional<NormalizedTxn> byMessageId(String id) {
            return all().stream().filter(t -> t.sourceMessageIds().contains(id)).findFirst();
        }
    }

    static NormalizedTxn event(String id, String amount, String account) {
        return new NormalizedTxn(account, OffsetDateTime.parse("2026-01-01T00:00:00+05:30").plusMinutes(new BigDecimal(amount).longValue()),
                Direction.DEBIT, new BigDecimal(amount), Category.SPEND, "Shop", List.of(id));
    }

    @Test void resumeAndDetectCorruption() {
        var source = new Source();
        var target = new Target();
        source.save(event("b","10.00","1111"));
        source.save(event("a","10.00","1111"));
        source.save(event("a","10.00","1111"));
        source.save(event("c","20.00","2222"));
        var migration = new Backfill(source,target);
        try {
            migration.run();
            throw new AssertionError("interruption expected");
        } catch (IllegalStateException failure) {
            if (!"simulated interruption".equals(failure.getMessage())) throw failure;
        }
        target.failAt = -1;
        if (!migration.run().equals(new Backfill.Result(4,1,3))) throw new AssertionError("resume");
        if (migration.run().written()!=0 || target.count()!=2) throw new AssertionError("replay");
        if (!target.byMessageId("b").orElseThrow().sourceMessageIds().equals(List.of("a","b")))
            throw new AssertionError("evidence lost");
        var checker = new ConsistencyChecker(source,target);
        if (!checker.check().isEmpty()) throw new AssertionError(checker.check());
        target.rows.remove(TransactionKey.of(event("c","20.00","2222")));
        target.save(event("c","20.01","2222"));
        if (checker.check().stream().noneMatch(d -> d.what().equals("message c amount")))
            throw new AssertionError("same-count amount change missed");
        target.save(event("extra","30.00","3333"));
        if (checker.check().stream().noneMatch(d -> d.inDocuments().contains("extra")))
            throw new AssertionError("unexpected account missed");
    }

    @Test void quoteComparisonHandlesUnquotedEventsAndDuplicateEvidence() {
        var a = event("a","10.00","1111");
        var b = event("b","20.00","1111");
        var c = event("c","30.00","1111");
        var d = event("d","40.00","1111");
        var result = Reports.reconciliation(List.of(d,a,b,b,c), Map.of("a",new BigDecimal("200.00"),
                "c",new BigDecimal("151.00"),"d",new BigDecimal("111.00")));
        var gaps = (List<?>) result.get("discrepancies");
        if (gaps.size()!=1 || !((Map<?,?>)gaps.get(0)).get("amount").equals("1.00"))
            throw new AssertionError(gaps);
    }
}
