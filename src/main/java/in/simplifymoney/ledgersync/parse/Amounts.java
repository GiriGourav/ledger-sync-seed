package in.simplifymoney.ledgersync.parse;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rupee amounts as banks write them.
 *
 * Handles the prefixes we see in practice - "Rs.", "Rs ", "INR " - and strips
 * the thousands separators before handing back a BigDecimal.
 */
public final class Amounts {

    private Amounts() {}

    // Match the complete numeric token before checking precision. Otherwise a
    // malformed or whole-rupee amount can be skipped in favour of the balance.
    private static final String RUPEES = "(?:Rs\\.?|INR)\\s*([0-9]+(?:,[0-9]+)*(?:\\.[0-9]+)?)";
    private static final Pattern AMOUNT = Pattern.compile(RUPEES, Pattern.CASE_INSENSITIVE);

    private static final Pattern BALANCE = Pattern.compile(
            "(?:Avl\\s*Bal|Available\\s*Balance|BalAvl|Avl\\s*Limit)\\s*:?\\s*"
                    + RUPEES,
            Pattern.CASE_INSENSITIVE);

    /** The transaction amount: the first rupee figure in the message. */
    public static BigDecimal first(String body) {
        Matcher m = AMOUNT.matcher(body);
        if (!m.find()) return null;
        Matcher balance = BALANCE.matcher(body);
        if (balance.find() && m.start() >= balance.start() && m.end() <= balance.end()) {
            return null; // a quoted balance is not a transaction amount
        }
        return toDecimal(m.group(1));
    }

    /** The balance the bank quoted, if it quoted one. */
    public static BigDecimal statedBalance(String body) {
        Matcher m = BALANCE.matcher(body);
        if (!m.find()) return null;
        return toDecimal(m.group(1));
    }

    private static BigDecimal toDecimal(String raw) {
        BigDecimal value = new BigDecimal(raw.replace(",", ""));
        return value.scale() <= 2 ? value.setScale(2) : null;
    }
}
