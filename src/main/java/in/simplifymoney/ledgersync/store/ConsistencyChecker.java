package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.*;
import in.simplifymoney.ledgersync.report.Reports;
import java.time.YearMonth;
import java.util.*;

/** Read-only migration audit. Also verifies the three public query paths. */
public final class ConsistencyChecker {
    private final LedgerStore sql;
    private final DocumentStore documents;

    public ConsistencyChecker(SqlLedgerStore sql, DocumentStore documents) {
        this((LedgerStore) sql, documents);
    }

    public ConsistencyChecker(LedgerStore sql, DocumentStore documents) {
        this.sql = sql;
        this.documents = documents;
    }

    private record Month(String account, YearMonth month) {
        static Month of(NormalizedTxn t) { return new Month(t.accountLast4(), YearMonth.from(t.occurredAt())); }
    }

    public List<Divergence> check() {
        List<Divergence> errors = new ArrayList<>();
        var expected = LedgerTransactions.unique(sql.all());
        Map<Month, List<NormalizedTxn>> months = new LinkedHashMap<>();
        Map<String, List<NormalizedTxn>> accounts = new TreeMap<>();
        for (var t : expected) {
            months.computeIfAbsent(Month.of(t), k -> new ArrayList<>()).add(t);
            accounts.computeIfAbsent(t.accountLast4(), k -> new ArrayList<>()).add(t);
            for (String id : t.sourceMessageIds()) {
                var actual = documents.byMessageId(id).orElse(null);
                String name = "message " + id;
                if (actual == null) {
                    errors.add(new Divergence(name, t.toString(), "missing"));
                    continue;
                }
                compare(errors, name + " account", t.accountLast4(), actual.accountLast4());
                compare(errors, name + " time", t.occurredAt(), actual.occurredAt());
                compare(errors, name + " direction", t.direction(), actual.direction());
                compare(errors, name + " amount", t.amount(), actual.amount());
                compare(errors, name + " category", t.category(), actual.category());
                compare(errors, name + " merchant", t.merchant(), actual.merchant());
                compare(errors, name + " evidence", t.sourceMessageIds(), actual.sourceMessageIds());
            }
        }
        if (documents instanceof LedgerStore full) {
            for (var t : full.all()) {
                months.putIfAbsent(Month.of(t), List.of());
                accounts.putIfAbsent(t.accountLast4(), List.of());
            }
            var left = sql.balances();
            var right = full.balances();
            var ids = new TreeSet<>(left.keySet());
            ids.addAll(right.keySet());
            for (String id : ids) compare(errors, "balance " + id, left.get(id), right.get(id));
        }
        months.forEach((month, rows) -> {
            var actual = documents.forAccountMonth(month.account(), month.month());
            var remaining = new HashSet<>(rows);
            NormalizedTxn previous = null;
            for (var t : actual) {
                if (!remaining.remove(t)) errors.add(new Divergence(month + " unexpected", "absent", t.toString()));
                if (previous != null && previous.occurredAt().isBefore(t.occurredAt()))
                    errors.add(new Divergence(month + " order", "newest first", t.toString()));
                previous = t;
            }
            for (var t : remaining) errors.add(new Divergence(month + " missing", t.toString(), "absent"));
        });
        accounts.forEach((account, rows) -> {
            var actual = documents.categoryTotals(account);
            Reports.byCategory(rows).forEach((category, amount) -> {
                var observed = actual.getOrDefault(category, java.math.BigDecimal.ZERO);
                if (amount.compareTo(observed) != 0)
                    errors.add(new Divergence(account + " total " + category, amount.toPlainString(), observed.toPlainString()));
            });
        });
        return errors;
    }

    private static void compare(List<Divergence> errors, String label, Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            errors.add(new Divergence(label, String.valueOf(expected), String.valueOf(actual)));
    }

    public record Divergence(String what, String inSql, String inDocuments) {}
}
