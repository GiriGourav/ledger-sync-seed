package in.simplifymoney.ledgersync.store;

import com.mongodb.ExplainVerbosity;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import in.simplifymoney.ledgersync.model.*;
import in.simplifymoney.ledgersync.report.Reports;
import org.bson.Document;
import org.bson.types.Decimal128;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.*;
import static com.mongodb.client.model.Filters.eq;

/** Local single-writer CLI. A persisted dirty flag makes interrupted totals refresh recoverable. */
public final class MongoLedger implements PersistentLedger {
    private MongoClient client;
    private MongoDatabase db;
    private MongoCollection<Document> events, totals, quotes;
    private final Set<String> dirty = new HashSet<>();
    private static final ReplaceOptions UPSERT = new ReplaceOptions().upsert(true);

    @Override public void open(String name) {
        client = MongoClients.create(System.getenv().getOrDefault("MONGO_URI", "mongodb://localhost:27017"));
        db = client.getDatabase(name);
        events = db.getCollection("events");
        totals = db.getCollection("totals");
        quotes = db.getCollection("quotes");
        events.createIndex(new Document("account",1).append("month",1).append("time",-1).append("_id",1));
        events.createIndex(Indexes.ascending("sources"), new IndexOptions().unique(true));
        for (var row : totals.find(eq("dirty", true))) dirty.add(row.getString("_id"));
        finishBatch();
    }

    private static Document encode(NormalizedTxn t) {
        return new Document("_id", TransactionKey.of(t).stableId())
                .append("account", t.accountLast4()).append("month", YearMonth.from(t.occurredAt()).toString())
                .append("time", t.occurredAt().toEpochSecond()).append("at", t.occurredAt().toString())
                .append("direction", t.direction().name()).append("amount", new Decimal128(t.amount()))
                .append("category", t.category().name()).append("merchant", t.merchant())
                .append("sources", t.sourceMessageIds());
    }

    private static NormalizedTxn decode(Document row) {
        return new NormalizedTxn(row.getString("account"), OffsetDateTime.parse(row.getString("at")),
                Direction.valueOf(row.getString("direction")), money(row,"amount"),
                Category.valueOf(row.getString("category")), row.getString("merchant"),
                row.getList("sources",String.class));
    }

    private static BigDecimal money(Document row, String key) {
        return row.get(key, Decimal128.class).bigDecimalValue().setScale(2);
    }

    private void markDirty(String account) {
        if (dirty.contains(account)) return;
        totals.updateOne(eq("_id",account), Updates.set("dirty",true), new UpdateOptions().upsert(true));
        dirty.add(account);
    }

    @Override public void save(NormalizedTxn txn) {
        var t = LedgerTransactions.canonical(txn);
        var filter = eq("_id", TransactionKey.of(t).stableId());
        var prior = events.find(filter).first();
        if (prior != null) {
            var existing = decode(prior);
            t = LedgerTransactions.merge(existing, t);
            if (existing.equals(t)) return;
        }
        markDirty(t.accountLast4());
        events.replaceOne(filter, encode(t), UPSERT);
    }

    @Override public void finishBatch() {
        for (String account : List.copyOf(dirty)) {
            var summary = new Document("_id",account);
            var sums = Reports.byCategory(List.of());
            for (var row : events.find(eq("account",account)).projection(Projections.include("category","amount"))) {
                sums.merge(Category.valueOf(row.getString("category")), money(row,"amount"), BigDecimal::add);
            }
            sums.forEach((category, value) -> summary.append(category.name(),new Decimal128(value)));
            totals.replaceOne(eq("_id",account), summary, UPSERT);
            dirty.remove(account);
        }
    }

    private FindIterable<Document> monthly(String account, YearMonth month) {
        return events.find(new Document("account",account).append("month",month.toString()))
                .sort(new Document("time",-1).append("_id",1));
    }

    @Override public List<NormalizedTxn> forAccountMonth(String account, YearMonth month) {
        return monthly(account,month).map(MongoLedger::decode).into(new ArrayList<>());
    }

    @Override public Map<Category,BigDecimal> categoryTotals(String account) {
        if (dirty.contains(account)) finishBatch();
        var result = Reports.byCategory(List.of());
        Document row = totals.find(eq("_id",account)).first();
        if (row != null) for (Category c : Category.values()) {
            if (row.containsKey(c.name())) result.put(c, money(row,c.name()));
        }
        return result;
    }

    @Override public Optional<NormalizedTxn> byMessageId(String id) {
        return Optional.ofNullable(events.find(eq("sources",id)).first()).map(MongoLedger::decode);
    }

    @Override public List<NormalizedTxn> all() {
        return events.find().map(MongoLedger::decode).into(new ArrayList<>());
    }

    @Override public long count() { return events.countDocuments(); }

    @Override public Map<String,BigDecimal> balances() {
        Map<String,BigDecimal> result = new HashMap<>();
        for (var row : quotes.find()) result.put(row.getString("_id"), money(row,"balance"));
        return result;
    }

    @Override public void recordBalances(Map<String,BigDecimal> batch) {
        batch.forEach((id,value) -> quotes.replaceOne(eq("_id",id),
                new Document("_id",id).append("balance",new Decimal128(value)), UPSERT));
    }

    private static void explain(String label, FindIterable<Document> query) {
        Document stats = query.explain(ExplainVerbosity.EXECUTION_STATS).get("executionStats", Document.class);
        System.out.printf("%s totalDocsExamined=%s nReturned=%s%n", label,
                stats.get("totalDocsExamined"), stats.get("nReturned"));
    }

    @Override public void benchmark() {
        if (!db.getName().matches("ledger_bench_[a-f0-9-]{36}") || count()!=0)
            throw new IllegalStateException("benchmark requires a new, isolated database");
        try {
            OffsetDateTime start = OffsetDateTime.parse("2025-01-01T00:00:00+05:30");
            List<Document> batch = new ArrayList<>();
            for (int i=0; i<100_000; i++) {
                String account = Integer.toString(1000 + i % 100);
                markDirty(account);
                var t = new NormalizedTxn(account,start.plusMinutes(5L*i),Direction.DEBIT,
                        BigDecimal.valueOf(10000L+i,2), Category.SPEND,"SHOP",List.of("bench-"+i));
                batch.add(encode(t));
                if (batch.size()==1000) {
                    events.insertMany(batch);
                    batch.clear();
                }
            }
            finishBatch();
            if (count()!=100_000) throw new IllegalStateException("incomplete benchmark");
            explain("month", monthly("1000",YearMonth.of(2025,1)));
            explain("totals", totals.find(eq("_id","1000")));
            explain("message", events.find(eq("sources","bench-0")));
        } finally {
            db.drop();
        }
    }

    @Override public void close() { client.close(); }
}
