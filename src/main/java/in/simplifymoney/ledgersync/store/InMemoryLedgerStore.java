package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.LedgerTransactions;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.TransactionKey;
import java.util.HashMap;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** In-memory, idempotent store used by SelfCheck and tests. */
public final class InMemoryLedgerStore implements LedgerStore {

    private final Map<TransactionKey, NormalizedTxn> rows = new LinkedHashMap<>();
    private final Map<String, BigDecimal> quotes = new HashMap<>();

    @Override public synchronized Map<String, BigDecimal> balances() { return Map.copyOf(quotes); }
    @Override public synchronized void recordBalances(Map<String, BigDecimal> batch) {
        quotes.putAll(batch);
    }

    private final Map<String, TransactionKey> messageKeys = new HashMap<>();

    @Override
    public synchronized void save(NormalizedTxn txn) {
        TransactionKey key = TransactionKey.of(txn);
        for (String id : txn.sourceMessageIds()) {
            TransactionKey existing = messageKeys.get(id);
            if (existing != null && !existing.equals(key)) {
                throw new IllegalArgumentException("conflicting source message " + id);
            }
        }
        rows.merge(key, LedgerTransactions.canonical(txn), LedgerTransactions::merge);
        txn.sourceMessageIds().forEach(id -> messageKeys.put(id, key));
    }

    @Override public synchronized List<NormalizedTxn> all() {
        return rows.values().stream().sorted(LedgerTransactions.ORDER).toList();
    }

    @Override public synchronized long count() { return rows.size(); }
}
