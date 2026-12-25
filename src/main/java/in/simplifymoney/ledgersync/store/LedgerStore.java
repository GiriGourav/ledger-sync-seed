package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;

/**
 * Where transactions live.
 *
 * save merges evidence for the same bank transaction. Repeating a save
 * does not create another transaction. Legacy SQL may contain pre-existing duplicates.
 */
public interface LedgerStore {

    void save(NormalizedTxn txn);

    List<NormalizedTxn> all();

    long count();
    default void finishBatch() {}

    /** Bank balance after an event, indexed by the upload quoting it. */
    default Map<String, BigDecimal> balances() { return Map.of(); }

    default void recordBalances(Map<String, BigDecimal> quotes) {
        if (!quotes.isEmpty()) throw new UnsupportedOperationException("balance evidence unavailable");
    }
}
