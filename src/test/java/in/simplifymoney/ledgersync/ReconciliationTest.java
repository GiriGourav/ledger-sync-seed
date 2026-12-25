package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.model.*;
import in.simplifymoney.ledgersync.report.Reports;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReconciliationTest {
    private static NormalizedTxn debit(int minute, String id) {
        return new NormalizedTxn("1111", OffsetDateTime.parse("2026-08-01T08:00:00+05:30").plusMinutes(minute),
                Direction.DEBIT, new BigDecimal("5.00"), Category.SPEND, "Shop", List.of(id));
    }

    @Test void includesUnquotedEventsAndResetsAtTheNextBankBalance() {
        var rows = List.of(debit(3,"d"), debit(1,"b"), debit(0,"a"), debit(2,"c"), debit(2,"c"));
        var quotes = Map.of("a",new BigDecimal("100.00"), "c",new BigDecimal("80.00"),
                "d",new BigDecimal("75.00"));
        var gaps = (List<?>) Reports.reconciliation(rows,quotes).get("discrepancies");
        assertEquals(1, gaps.size());
        assertEquals("10.00", ((Map<?,?>)gaps.get(0)).get("amount"));
    }
}
