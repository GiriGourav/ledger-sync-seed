package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.NormalizedTxn;
import java.util.List;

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
}
