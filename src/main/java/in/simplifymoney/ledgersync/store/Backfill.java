package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.LedgerTransactions;

/** Resume by comparing the canonical SQL evidence with persisted documents. */
public final class Backfill {
    private final LedgerStore source;
    private final DocumentStore target;

    public Backfill(SqlLedgerStore source, DocumentStore target) {
        this((LedgerStore) source, target);
    }

    public Backfill(LedgerStore source, DocumentStore target) {
        this.source = source;
        this.target = target;
    }

    public Result run() {
        var rows = source.all();
        var unique = LedgerTransactions.unique(rows);
        LedgerTransactions.requireUniqueSourceIds(unique);
        long written = 0;
        for (var t : unique) {
            if (target.byMessageId(t.sourceMessageIds().get(0)).filter(t::equals).isPresent()) continue;
            target.save(t);
            written++;
        }
        if (target instanceof LedgerStore store) {
            store.recordBalances(source.balances());
            store.finishBatch();
        }
        return new Result(rows.size(), written, rows.size() - written);
    }

    public record Result(long read, long written, long skipped) {}
}
