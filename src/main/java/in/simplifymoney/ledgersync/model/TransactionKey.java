package in.simplifymoney.ledgersync.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Identity from bank event data, rather than upload ID, sender, received_at
 * or device ID. The same account/time/direction/amount/merchant may arrive
 * in different SMS formats or as an email.
 */
public record TransactionKey(String accountLast4, OffsetDateTime occurredAt,
                             Direction direction, BigDecimal amount, String merchant) {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    public TransactionKey {
        occurredAt = occurredAt.withOffsetSameInstant(IST);
        amount = amount.setScale(2);
        merchant = normalizeMerchant(merchant);
    }

    public static TransactionKey of(NormalizedTxn t) {
        return new TransactionKey(t.accountLast4(), t.occurredAt(), t.direction(),
                t.amount(), t.merchant());
    }

    public static String normalizeMerchant(String merchant) {
        return merchant == null ? "" : merchant.strip().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    /** Stable, delimiter-safe document key shared by ingestion and migration. */
    public String stableId() {
        StringBuilder value = new StringBuilder();
        for (String part : new String[]{accountLast4, occurredAt.toString(), direction.name(),
                amount.toPlainString(), merchant}) {
            value.append(part.length()).append(':').append(part);
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
