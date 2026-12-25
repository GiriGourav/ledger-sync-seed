package in.simplifymoney.ledgersync.parse;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain-text transaction alerts from the supported bank mailboxes. */
public final class EmailParser implements MessageParser {

    private static final Set<String> SENDERS = Set.of(
            "alerts@hdfcbank.net", "alerts@icicibank.com");

    // The bank's transaction time is the Date header, not received_at.
    // Match the completed debit/credit sentence, not any currency mention.
    private static final Pattern ALERT = Pattern.compile(
            "Date: (?<when>[^\\r\\n]+)\\R"
                    + "Subject: Transaction alert on your account\\R\\R"
                    + "Dear Customer,\\R\\R"
                    + "Your account ending (?<acct>\\d{4}) has been (?<dir>debited|credited)"
                    + " with (?<amount>" + Amounts.RUPEES + ")\\.\\R"
                    + "Merchant / Remarks: (?<merchant>[^\\r\\n]+)\\R"
                    + "Transaction reference: \\d+\\R\\R"
                    + "This is a system generated email\\.\\s*");

    @Override
    public boolean supports(RawMessage m) {
        return "email".equals(m.channel()) && SENDERS.contains(m.sender());
    }

    @Override
    public Optional<ParsedTxn> parse(RawMessage m) {
        Matcher alert = ALERT.matcher(m.body());
        if (!alert.matches()) return Optional.empty();
        BigDecimal amount = Amounts.first(alert.group("amount"));
        OffsetDateTime when = Dates.emailIst(alert.group("when"));
        if (amount == null || amount.signum() <= 0 || when == null) return Optional.empty();
        Direction direction = "debited".equals(alert.group("dir"))
                ? Direction.DEBIT : Direction.CREDIT;
        return Optional.of(new ParsedTxn(alert.group("acct"), when, direction, amount,
                alert.group("merchant").trim(), null, m.messageId()));
    }
}
