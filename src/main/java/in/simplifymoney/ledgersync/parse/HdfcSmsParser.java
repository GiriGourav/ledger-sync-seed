package in.simplifymoney.ledgersync.parse;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HDFC completed transactions: legacy account, multi-line account and card SMS. */
public final class HdfcSmsParser implements MessageParser {

    public static final String SENDER = "AD-HDFCBK-S";

    private static final String AMOUNT = "(?<amount>" + Amounts.RUPEES + ")";

    private static final Pattern V1 = Pattern.compile(
            "^" + AMOUNT + " (?<dir>debited from|credited to) a/c \\*\\*(?<acct>\\d{4}) "
                    + "on (?<when>\\d{2}-\\d{2}-\\d{2} at \\d{2}:\\d{2}) "
                    + "(?:to|by) (?<merchant>[^\\r\\n]+?)\\.(?=\\s*(?:Avl Bal|Not you|$))");

    private static final Pattern V2 = Pattern.compile(
            "^(?<dir>Sent|Received) " + AMOUNT + "\\R(?:To|From): (?<merchant>[^\\r\\n]+)\\R"
                    + "On: (?<when>\\d{2} [A-Za-z]{3} \\d{2} \\d{2}:\\d{2})\\R"
                    + "A/c: XX(?<acct>\\d{4})(?=\\R|$)");

    private static final Pattern CARD = Pattern.compile(
            "^" + AMOUNT + " spent on HDFC Bank Card x(?<acct>\\d{4}) at (?<merchant>[^\\r\\n]+?) "
                    + "on (?<when>\\d{2}-\\d{2}-\\d{2} \\d{2}:\\d{2})\\."
                    + "(?=\\s*(?:Avl Limit|Not you|$))");

    @Override
    public boolean supports(RawMessage m) {
        return "sms".equals(m.channel()) && SENDER.equals(m.sender());
    }

    @Override
    public Optional<ParsedTxn> parse(RawMessage m) {
        Matcher v1 = V1.matcher(m.body());
        if (v1.find()) {
            Direction d = v1.group("dir").startsWith("debited")
                    ? Direction.DEBIT : Direction.CREDIT;
            return build(m, v1, d, v1.group("when").replace(" at ", " "));
        }

        Matcher v2 = V2.matcher(m.body());
        if (v2.find()) {
            Direction d = "Sent".equals(v2.group("dir"))
                    ? Direction.DEBIT : Direction.CREDIT;
            return build(m, v2, d, v2.group("when"));
        }

        Matcher card = CARD.matcher(m.body());
        if (card.find()) return build(m, card, Direction.DEBIT, card.group("when"));
        return Optional.empty();
    }

    private Optional<ParsedTxn> build(RawMessage m, Matcher match, Direction dir, String when) {
        BigDecimal amount = Amounts.first(match.group("amount"));
        OffsetDateTime at = Dates.ist(when);
        if (amount == null || amount.signum() <= 0 || at == null) return Optional.empty();
        return Optional.of(new ParsedTxn(match.group("acct"), at, dir, amount,
                match.group("merchant").trim(),
                match.pattern() == CARD ? null : Amounts.statedBalance(m.body()), m.messageId()));
    }
}
