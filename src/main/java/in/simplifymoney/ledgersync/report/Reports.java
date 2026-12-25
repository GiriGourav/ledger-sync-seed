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

    public static Map<String, Object> reconciliation(List<NormalizedTxn> ledger) {
        throw new UnsupportedOperationException("reconciliation is not implemented");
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
