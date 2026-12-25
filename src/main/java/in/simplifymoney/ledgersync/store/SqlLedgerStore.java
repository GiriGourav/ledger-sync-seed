package in.simplifymoney.ledgersync.store;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.LedgerTransactions;
import in.simplifymoney.ledgersync.model.TransactionKey;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.HashMap;
import java.util.List;

/**
 * The store this service has used since it was written: a single relational
 * table, reached over plain JDBC.
 *
 * The driver is a runtime dependency (see build.gradle) - this class compiles
 * against the JDK alone.
 */
public final class SqlLedgerStore implements LedgerStore, AutoCloseable {

    private static final String URL_PREFIX = "jdbc:h2:";
    private final Connection conn;

    public SqlLedgerStore(Path dbFile) {
        try {
            this.conn = DriverManager.getConnection(
                    URL_PREFIX + dbFile.toAbsolutePath() + ";MODE=PostgreSQL", "sa", "");
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "could not open the ledger database at " + dbFile
                            + " (is the H2 driver on the runtime classpath?)", e);
        }
    }

    /** Applies every db/migration/V*.sql in filename order. */
    public void migrate(Path migrationDir) {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS schema_history ("
                    + "  filename VARCHAR(200) PRIMARY KEY,"
                    + "  applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");

            List<Path> files;
            try (var s = Files.list(migrationDir)) {
                files = s.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList();
            }
            for (Path f : files) {
                String name = f.getFileName().toString();
                try (PreparedStatement q = conn.prepareStatement(
                        "SELECT 1 FROM schema_history WHERE filename = ?")) {
                    q.setString(1, name);
                    try (ResultSet rs = q.executeQuery()) {
                        if (rs.next()) continue;
                    }
                }
                String sql = Files.readString(f);
                for (String stmt : sql.split(";")) {
                    if (!stmt.isBlank()) st.execute(stmt);
                }
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO schema_history(filename) VALUES (?)")) {
                    ins.setString(1, name);
                    ins.executeUpdate();
                }
                System.out.println("applied " + name);
            }
        } catch (Exception e) {
            throw new IllegalStateException("migration failed", e);
        }
    }

    /**
     * Consolidate matching legacy rows when writing a transaction, then insert
     * the merged evidence once. Old untouched duplicates remain readable for
     * the backfill exercise. The embedded CLI is a single-writer store.
     */
    @Override
    public synchronized void save(NormalizedTxn t) {
        TransactionKey key = TransactionKey.of(t);
        NormalizedTxn merged = LedgerTransactions.canonical(t);
        List<Long> matches = new ArrayList<>();
        try {
            conn.setAutoCommit(false);
            try (PreparedStatement q = conn.prepareStatement(
                    "SELECT id, account_last4, occurred_at, direction, amount, category,"
                            + " merchant, source_message_ids FROM ledger"
                            + " WHERE account_last4=? AND direction=? AND amount=? FOR UPDATE")) {
                q.setString(1, key.accountLast4());
                q.setString(2, key.direction().name());
                q.setBigDecimal(3, key.amount());
                try (ResultSet rs = q.executeQuery()) {
                    while (rs.next()) {
                        NormalizedTxn row = readTxn(rs, 2);
                        if (key.equals(TransactionKey.of(row))) {
                            matches.add(rs.getLong(1));
                            merged = LedgerTransactions.merge(row, merged);
                        }
                    }
                }
            }

            try (PreparedStatement del = conn.prepareStatement("DELETE FROM ledger WHERE id=?")) {
                for (Long id : matches) {
                    del.setLong(1, id);
                    del.addBatch();
                }
                if (!matches.isEmpty()) del.executeBatch();
            }
            insert(merged);
            conn.commit();
        } catch (SQLException | RuntimeException failure) {
            try {
                conn.rollback();
            } catch (SQLException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw new IllegalStateException("could not upsert " + t, failure);
        } finally {
            try {
                conn.setAutoCommit(true);
            } catch (SQLException e) {
                throw new IllegalStateException("could not reset SQL transaction", e);
            }
        }
    }

    private void insert(NormalizedTxn t) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO ledger(account_last4, occurred_at, direction, amount,"
                        + " category, merchant, source_message_ids)"
                        + " VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, t.accountLast4());
            ps.setString(2, t.occurredAt().toString());
            ps.setString(3, t.direction().name());
            ps.setBigDecimal(4, t.amount());
            ps.setString(5, t.category().name());
            ps.setString(6, t.merchant());
            ps.setString(7, String.join(",", t.sourceMessageIds()));
            ps.executeUpdate();
        }
    }

    private static NormalizedTxn readTxn(ResultSet rs, int start) throws SQLException {
        return new NormalizedTxn(
                rs.getString(start),
                OffsetDateTime.parse(rs.getString(start + 1)),
                Direction.valueOf(rs.getString(start + 2)),
                rs.getBigDecimal(start + 3).setScale(2),
                Category.valueOf(rs.getString(start + 4)),
                rs.getString(start + 5),
                Arrays.stream(rs.getString(start + 6).split(","))
                        .filter(s -> !s.isBlank()).toList());
    }

    @Override
    public List<NormalizedTxn> all() {
        List<NormalizedTxn> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT account_last4, occurred_at, direction, amount, category,"
                             + " merchant, source_message_ids FROM ledger ORDER BY occurred_at, id")) {
            while (rs.next()) {
                out.add(readTxn(rs, 1));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("could not read the ledger", e);
        }
        return out;
    }

    @Override
    public long count() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM ledger")) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new IllegalStateException("could not count the ledger", e);
        }
    }

    @Override public Map<String, BigDecimal> balances() {
        Map<String, BigDecimal> result = new HashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT message_id, amount FROM balance_quotes")) {
            while (rs.next()) result.put(rs.getString(1), rs.getBigDecimal(2));
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException("reading balance quotes", e);
        }
    }

    @Override public void recordBalances(Map<String, BigDecimal> quotes) {
        if (quotes.isEmpty()) return;
        try (PreparedStatement ps = conn.prepareStatement(
                "MERGE INTO balance_quotes (message_id, amount) KEY(message_id) VALUES (?,?)")) {
            for (var entry : quotes.entrySet()) {
                ps.setString(1, entry.getKey());
                ps.setBigDecimal(2, entry.getValue());
                ps.addBatch();
            }
            ps.executeBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("saving balance quotes", e);
        }
    }

    public BigDecimal sumAmounts() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT SUM(amount) FROM ledger")) {
            return rs.next() && rs.getBigDecimal(1) != null
                    ? rs.getBigDecimal(1).setScale(2) : BigDecimal.ZERO.setScale(2);
        } catch (SQLException e) {
            throw new IllegalStateException("could not total the ledger", e);
        }
    }

    @Override
    public void close() {
        try { conn.close(); } catch (SQLException ignored) { }
    }
}
