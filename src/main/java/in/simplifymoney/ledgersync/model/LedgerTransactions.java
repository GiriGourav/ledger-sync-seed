package in.simplifymoney.ledgersync.model;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Canonical identity/evidence operations, shared by every storage engine. */
public final class LedgerTransactions {
    private LedgerTransactions() {}

    public static final Comparator<NormalizedTxn> ORDER =
            Comparator.comparing(NormalizedTxn::occurredAt)
                    .thenComparing(NormalizedTxn::accountLast4)
                    .thenComparing(NormalizedTxn::direction)
                    .thenComparing(NormalizedTxn::amount)
                    .thenComparing(t -> TransactionKey.normalizeMerchant(t.merchant()));

    public static NormalizedTxn canonical(NormalizedTxn t) {
        TransactionKey key = TransactionKey.of(t);
        return new NormalizedTxn(key.accountLast4(), key.occurredAt(), key.direction(),
                key.amount(), t.category(), t.merchant().strip(),
                List.copyOf(new TreeSet<>(t.sourceMessageIds())));
    }

    /** Union evidence; the incoming category is the current classification. */
    public static NormalizedTxn merge(NormalizedTxn previous, NormalizedTxn incoming) {
        if (!TransactionKey.of(previous).equals(TransactionKey.of(incoming))) {
            throw new IllegalArgumentException("cannot merge different transactions");
        }
        var ids = new TreeSet<>(previous.sourceMessageIds());
        ids.addAll(incoming.sourceMessageIds());
        String a = previous.merchant().strip();
        String b = incoming.merchant().strip();
        // Stable display value regardless of arrival order.
        String merchant = a.compareTo(b) <= 0 ? a : b;
        TransactionKey key = TransactionKey.of(incoming);
        return new NormalizedTxn(key.accountLast4(), key.occurredAt(), key.direction(),
                key.amount(), incoming.category(), merchant, List.copyOf(ids));
    }

    public static Map<TransactionKey, NormalizedTxn> index(Collection<NormalizedTxn> transactions) {
        Map<TransactionKey, NormalizedTxn> result = new LinkedHashMap<>();
        for (NormalizedTxn t : transactions) {
            result.merge(TransactionKey.of(t), canonical(t), LedgerTransactions::merge);
        }
        return result;
    }

    public static List<NormalizedTxn> unique(Collection<NormalizedTxn> transactions) {
        return index(transactions).values().stream().sorted(ORDER).toList();
    }

    public static void requireUniqueSourceIds(Collection<NormalizedTxn> transactions) {
        Map<String, TransactionKey> keys = new LinkedHashMap<>();
        for (NormalizedTxn t : transactions) {
            TransactionKey key = TransactionKey.of(t);
            for (String id : t.sourceMessageIds()) {
                TransactionKey previous = keys.putIfAbsent(id, key);
                if (previous != null && !previous.equals(key)) {
                    throw new IllegalArgumentException("source message " + id
                            + " is evidence for conflicting transactions");
                }
            }
        }
    }
}
