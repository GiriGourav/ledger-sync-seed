package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.ingest.IngestService;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.report.Reports;
import in.simplifymoney.ledgersync.store.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;

public final class App {
    private static final Path DB = Path.of("data", "ledger");
    private static final Path MIGRATIONS = Path.of("db", "migration");

    private static PersistentLedger open(String name) {
        var provider = ServiceLoader.load(PersistentLedger.class).findFirst()
                .orElseThrow(() -> new IllegalStateException("Run through Gradle or Compose for MongoDB support"));
        provider.open(name);
        return provider;
    }

    private static void ingest(LedgerStore store, String file) throws Exception {
        System.out.println(new IngestService(new Parsers(), store).ingestFile(Path.of(file)));
        System.out.println("Ledger rows " + store.count());
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException(
                "pipeline <file> <dir> | migrate | ingest <file> | report <dir> | backfill | check | benchmark");
        switch (args[0]) {
            case "pipeline" -> {
                if (args.length != 3) throw new IllegalArgumentException("pipeline <file> <dir>");
                var store = new InMemoryLedgerStore();
                ingest(store, args[1]);
                Reports.write(Path.of(args[2]), store);
            }
            case "migrate", "backfill", "check" -> {
                Files.createDirectories(DB.getParent());
                try (var sql = new SqlLedgerStore(DB)) {
                    sql.migrate(MIGRATIONS);
                    if (args[0].equals("migrate")) {
                        System.out.println("Legacy SQL rows " + sql.count());
                        return;
                    }
                    // Keep the historical SQL snapshot separate from corpus-only reports.
                    try (var target = open("ledger_legacy")) {
                        if (args[0].equals("backfill")) System.out.println(new Backfill(sql, target).run());
                        else {
                            var errors = new ConsistencyChecker(sql, target).check();
                            errors.forEach(System.out::println);
                            if (!errors.isEmpty()) throw new IllegalStateException(errors.size() + " differences");
                            System.out.println("SQL and migrated documents agree");
                        }
                    }
                }
            }
            case "ingest", "report" -> {
                if (args.length != 2) throw new IllegalArgumentException("provide input file or output directory");
                try (var ledger = open("ledger_live")) {
                    if (args[0].equals("ingest")) ingest(ledger, args[1]);
                    else Reports.write(Path.of(args[1]), ledger);
                }
            }
            case "benchmark" -> {
                try (var target = open("ledger_bench_" + java.util.UUID.randomUUID())) {
                    target.benchmark();
                }
            }
            default -> throw new IllegalArgumentException("Unknown command " + args[0]);
        }
    }
}
