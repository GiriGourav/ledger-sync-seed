package in.simplifymoney.ledgersync.report;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.LedgerTransactions;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Produces the ledger, account summaries, and reconciliation documents. */
public final class Reports {

    private Reports() {}

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    public static Map<String, Object> summary(List<NormalizedTxn> ledger) {
        Map<String, Totals> totals = new TreeMap<>();
        for (NormalizedTxn t : ledger) {
            Totals a = totals.computeIfAbsent(t.accountLast4(), k -> new Totals());
            switch (t.category()) {
                case SPEND -> a.spend = a.spend.add(t.amount());
                case INCOME -> a.income = a.income.add(t.amount());
                case MICRO -> {
                    a.microCount++;
                    a.microTotal = a.microTotal.add(t.amount());
                }
                case TRANSFER -> {
                    if (t.direction() == Direction.DEBIT) a.transferredOut = a.transferredOut.add(t.amount());
                    else a.transferredIn = a.transferredIn.add(t.amount());
                }
            }
        }

        Map<String, Object> accounts = new LinkedHashMap<>();
        totals.forEach((acct, a) -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("spend", a.spend.toPlainString());
            value.put("income", a.income.toPlainString());
            value.put("micro_count", a.microCount);
            value.put("micro_total", a.microTotal.toPlainString());
            value.put("transferred_out", a.transferredOut.toPlainString());
            value.put("transferred_in", a.transferredIn.toPlainString());
            accounts.put(acct, value);
        });
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("accounts", accounts);
        return doc;
    }

    private static final class Totals {
        BigDecimal spend = ZERO;
        BigDecimal income = ZERO;
        int microCount = 0;
        BigDecimal microTotal = ZERO;
        BigDecimal transferredOut = ZERO;
        BigDecimal transferredIn = ZERO;
    }

    public static Map<String, Object> ledgerDocument(List<NormalizedTxn> ledger) {
        List<Object> rows = ledger.stream().sorted(LedgerTransactions.ORDER).map(t -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("account_last4", t.accountLast4());
            r.put("occurred_at", t.occurredAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
            r.put("direction", t.direction().name().toLowerCase(Locale.ROOT));
            r.put("amount", t.amount().toPlainString());
            r.put("category", t.category().name());
            r.put("merchant", t.merchant());
            r.put("source_message_ids", t.sourceMessageIds());
            return (Object) r;
        }).toList();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("transactions", rows);
        return doc;
    }

    /** A ledger without any bank quotes has no comparable checkpoints. */
    public static Map<String, Object> reconciliation(List<NormalizedTxn> ledger) {
        return reconciliation(ledger, Map.of());
    }

    private record Checkpoint(BigDecimal balance, String at) {}

    /** Compare each bank quote to the previous quote plus all intervening events. */
    public static Map<String, Object> reconciliation(List<NormalizedTxn> ledger,
                                                      Map<String, BigDecimal> quotes) {
        var gaps = new java.util.ArrayList<Map<String, Object>>();
        Map<String, Checkpoint> running = new TreeMap<>();
        for (NormalizedTxn t : LedgerTransactions.unique(ledger)) {
            String account = t.accountLast4();
            String at = t.occurredAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            Checkpoint previous = running.get(account);
            BigDecimal change = t.direction() == Direction.CREDIT ? t.amount() : t.amount().negate();
            BigDecimal expected = previous == null ? null : previous.balance().add(change);
            var values = new java.util.TreeSet<BigDecimal>();
            for (String id : t.sourceMessageIds()) {
                BigDecimal quote = quotes.get(id);
                if (quote != null) values.add(quote);
            }
            if (values.isEmpty()) {
                if (previous != null) running.put(account, new Checkpoint(expected, previous.at()));
                continue;
            }
            if (values.size() > 1) {
                gaps.add(gap(account, at, values.last().subtract(values.first()),
                        "Conflicting bank balances for the same event " + values));
                running.remove(account);
                continue;
            }
            BigDecimal observed = values.first();
            if (expected != null && observed.compareTo(expected) != 0) {
                BigDecimal difference = observed.subtract(expected);
                String direction = difference.signum() < 0 ? "debit" : "credit";
                gaps.add(gap(account, at, difference.abs(), "Unexplained net " + direction
                        + " since " + previous.at() + ". Expected " + expected.toPlainString()
                        + ", bank reported " + observed.toPlainString()
                        + ". Timestamp marks detection. Exact event time unknown."));
            }
            running.put(account, new Checkpoint(observed, at));
        }
        return Map.of("discrepancies", gaps);
    }

    private static Map<String, Object> gap(String account, String at, BigDecimal amount, String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("account_last4", account);
        row.put("occurred_at", at);
        row.put("amount", amount.toPlainString());
        row.put("note", note);
        return row;
    }

    public static void write(java.nio.file.Path out, in.simplifymoney.ledgersync.store.LedgerStore store)
            throws java.io.IOException {
        java.nio.file.Files.createDirectories(out);
        var ledger = LedgerTransactions.unique(store.all());
        writeFile(out, "ledger.json", ledgerDocument(ledger));
        writeFile(out, "summary.json", summary(ledger));
        writeFile(out, "reconciliation.json", reconciliation(ledger, store.balances()));
    }

    private static void writeFile(java.nio.file.Path dir, String name, Map<String, Object> data)
            throws java.io.IOException {
        java.nio.file.Files.writeString(dir.resolve(name),
                in.simplifymoney.ledgersync.json.Json.writePretty(data) + "\n");
    }

    public static Map<Category, BigDecimal> byCategory(List<NormalizedTxn> ledger) {
        Map<Category, BigDecimal> out = new LinkedHashMap<>();
        for (Category c : Category.values()) out.put(c, ZERO);
        for (NormalizedTxn t : ledger) {
            out.put(t.category(), out.get(t.category()).add(t.amount()));
        }
        return out;
    }
}
