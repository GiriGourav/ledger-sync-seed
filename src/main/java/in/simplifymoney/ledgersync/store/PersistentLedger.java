package in.simplifymoney.ledgersync.store;

/** Runtime provider kept separate from the offline JDK-only pipeline. */
public interface PersistentLedger extends DocumentStore, LedgerStore, AutoCloseable {
    void open(String database);
    void benchmark();
    @Override void close();
}
