package in.simplifymoney.ledgersync.parse;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;

/**
 * Bank SMS carry a local date and time and no timezone. The customer, the bank
 * and the branch are all in India, so these are IST.
 */
public final class Dates {

    private Dates() {}

    public static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    private static final List<DateTimeFormatter> SMS_FORMATS = List.of(
            strict("dd-MM-uu HH:mm"),
            strict("dd/MM/uuuu HH:mm"),
            strict("dd MMM uu HH:mm"),
            strict("dd-MMM-uuuu HH:mm"));

    private static DateTimeFormatter strict(String pattern) {
        return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)
                .withResolverStyle(ResolverStyle.STRICT);
    }

    /** The bank email Date header includes the offset; normalize it to IST. */
    public static OffsetDateTime emailIst(String header) {
        try {
            return OffsetDateTime.parse(header.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .withOffsetSameInstant(IST);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /** Parse a local date-time written by a bank, as IST. */
    public static OffsetDateTime ist(String dateAndTime) {
        for (DateTimeFormatter f : SMS_FORMATS) {
            try {
                return LocalDateTime.parse(dateAndTime.trim(), f).atOffset(IST);
            } catch (DateTimeParseException ignored) {
                // try the next shape
            }
        }
        return null;
    }
}
