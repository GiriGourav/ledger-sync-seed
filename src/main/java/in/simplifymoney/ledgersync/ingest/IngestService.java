package in.simplifymoney.ledgersync.ingest;

import in.simplifymoney.ledgersync.json.Json;
import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.TransactionKey;
import in.simplifymoney.ledgersync.model.LedgerTransactions;
import in.simplifymoney.ledgersync.model.RawMessage;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import in.simplifymoney.ledgersync.store.LedgerStore;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Parses messages, groups evidence by bank transaction identity and upserts
 * only new/changed ledger rows. The full accumulated ledger is considered
 * so overlapping batches and repeated uploads behave consistently.
 */
public final class IngestService {

    private final Parsers parsers;
    private final LedgerStore store;

    public IngestService(Parsers parsers, LedgerStore store) {
        this.parsers = parsers;
        this.store = store;
    }

    public Stats ingestFile(Path corpus) throws IOException {
        List<RawMessage> messages = readCorpus(corpus);
        Map<TransactionKey, NormalizedTxn> before = LedgerTransactions.index(store.all());
        Map<TransactionKey, NormalizedTxn> merged = new LinkedHashMap<>(before);
        Map<String, BigDecimal> quotes = new LinkedHashMap<>();
        int skipped = 0;
        for (RawMessage m : messages) {
            Optional<ParsedTxn> p = parsers.parse(m);
            if (p.isEmpty()) {
                skipped++;
                continue;
            }
            ParsedTxn parsed = p.get();
            if (parsed.statedBalance() != null) {
                BigDecimal other = quotes.putIfAbsent(parsed.sourceMessageId(), parsed.statedBalance());
                if (other != null && other.compareTo(parsed.statedBalance()) != 0)
                    throw new IllegalArgumentException("conflicting quote for " + parsed.sourceMessageId());
            }
            NormalizedTxn t = toTransaction(parsed);
            merged.merge(TransactionKey.of(t), LedgerTransactions.canonical(t), LedgerTransactions::merge);
        }

        LedgerTransactions.requireUniqueSourceIds(merged.values());
        Map<String, BigDecimal> oldQuotes = store.balances();
        quotes.entrySet().removeIf(e -> {
            BigDecimal old = oldQuotes.get(e.getKey());
            if (old == null) return false;
            if (old.compareTo(e.getValue()) != 0)
                throw new IllegalArgumentException("changed quote for " + e.getKey());
            return true;
        });
        int written = 0;
        for (NormalizedTxn classified : TransactionCategorizer.classify(merged.values())) {
            if (!classified.equals(before.get(TransactionKey.of(classified)))) {
                store.save(classified);
                written++;
            }
        }
        store.recordBalances(quotes);
        store.finishBatch();
        return new Stats(messages.size(), written, skipped);
    }

    public static List<RawMessage> readCorpus(Path corpus) throws IOException {
        List<RawMessage> out = new ArrayList<>();
        try (Stream<String> lines = Files.lines(corpus)) {
            for (String line : (Iterable<String>) lines.filter(s -> !s.isBlank())::iterator) {
                Map<String, Object> o = Json.parseObject(line);
                out.add(new RawMessage(
                        (String) o.get("message_id"),
                        (String) o.get("channel"),
                        (String) o.get("sender"),
                        OffsetDateTime.parse((String) o.get("received_at")),
                        (String) o.get("device_id"),
                        (String) o.get("body")));
            }
        }
        return out;
    }

    private NormalizedTxn toTransaction(ParsedTxn p) {
        Category c = p.direction() == Direction.DEBIT ? Category.SPEND : Category.INCOME;
        return new NormalizedTxn(p.accountLast4(), p.occurredAt(), p.direction(),
                p.amount(), c, p.merchant(), List.of(p.sourceMessageId()));
    }

    public record Stats(int messagesRead, int transactionsWritten, int messagesSkipped) {}
}
