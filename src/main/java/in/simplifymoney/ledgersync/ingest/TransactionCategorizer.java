package in.simplifymoney.ledgersync.ingest;

import in.simplifymoney.ledgersync.model.Category;
import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.LedgerTransactions;
import in.simplifymoney.ledgersync.model.NormalizedTxn;
import in.simplifymoney.ledgersync.model.TransactionKey;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Collection;

/** Classify the complete set of known bank events (not individual uploads). */
public final class TransactionCategorizer {

    private static final BigDecimal MICRO_LIMIT = new BigDecimal("100.00");
    private static final Duration TRANSFER_WINDOW = Duration.ofMinutes(5);

    private TransactionCategorizer() {}

    public static List<NormalizedTxn> classify(Collection<NormalizedTxn> transactions) {
        // Group transfer candidates by amount, normalized bank descriptor and direction.
        Map<CandidateKey, List<NormalizedTxn>> candidates = new HashMap<>();
        for (NormalizedTxn t : transactions) {
            if (isTransferRail(t.merchant())) {
                candidates.computeIfAbsent(CandidateKey.of(t, t.direction()), k -> new ArrayList<>()).add(t);
            }
        }
        candidates.values().forEach(list -> list.sort(Comparator.comparing(t -> t.occurredAt().toInstant())));

        // A pair must be unique in both directions. Never choose an arbitrary
        // counterpart when several equal-amount events could be a match.
        Map<TransactionKey, TransactionKey> uniquePartners = new HashMap<>();
        for (NormalizedTxn t : transactions) {
            if (!isTransferRail(t.merchant())) continue;
            Direction opposite = t.direction() == Direction.DEBIT ? Direction.CREDIT : Direction.DEBIT;
            List<NormalizedTxn> possible = candidates.getOrDefault(CandidateKey.of(t, opposite), List.of());
            Instant center = t.occurredAt().toInstant();
            Instant earliest = center.minus(TRANSFER_WINDOW);
            Instant latest = center.plus(TRANSFER_WINDOW);
            TransactionKey match = null;
            boolean ambiguous = false;
            for (int i = lowerBound(possible, earliest); i < possible.size(); i++) {
                NormalizedTxn other = possible.get(i);
                if (other.occurredAt().toInstant().isAfter(latest)) break;
                if (other.accountLast4().equals(t.accountLast4())) continue;
                if (match != null) {
                    ambiguous = true;
                    break;
                }
                match = TransactionKey.of(other);
            }
            if (!ambiguous && match != null) uniquePartners.put(TransactionKey.of(t), match);
        }

        List<NormalizedTxn> classified = new ArrayList<>();
        for (NormalizedTxn t : transactions) {
            TransactionKey identity = TransactionKey.of(t);
            TransactionKey partner = uniquePartners.get(identity);
            Category category;
            if (partner != null && identity.equals(uniquePartners.get(partner))) category = Category.TRANSFER;
            else if (t.direction() == Direction.CREDIT) category = Category.INCOME;
            else if (isUpi(t.merchant()) && t.amount().compareTo(MICRO_LIMIT) <= 0) category = Category.MICRO;
            else category = Category.SPEND;

            classified.add(new NormalizedTxn(t.accountLast4(), t.occurredAt(), t.direction(),
                    t.amount(), category, t.merchant(), t.sourceMessageIds()));
        }
        return classified.stream().sorted(LedgerTransactions.ORDER).toList();
    }

    private static boolean isUpi(String merchant) {
        String m = TransactionKey.normalizeMerchant(merchant);
        return m.equals("UPI") || m.startsWith("UPI/") || m.startsWith("UPI ");
    }

    private static boolean isTransferRail(String merchant) {
        String m = TransactionKey.normalizeMerchant(merchant);
        return m.matches("^(?:IMPS|NEFT|RTGS)(?:[/ ].*|$)")
                || m.startsWith("UPI/P2P/");
    }

    private static int lowerBound(List<NormalizedTxn> list, Instant bound) {
        int low = 0, high = list.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (list.get(mid).occurredAt().toInstant().isBefore(bound)) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    private record CandidateKey(BigDecimal amount, String merchant, Direction direction) {
        static CandidateKey of(NormalizedTxn t, Direction direction) {
            return new CandidateKey(t.amount(), TransactionKey.normalizeMerchant(t.merchant()), direction);
        }
    }
}
