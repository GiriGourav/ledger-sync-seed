package in.simplifymoney.ledgersync;

import in.simplifymoney.ledgersync.model.Direction;
import in.simplifymoney.ledgersync.model.RawMessage;
import in.simplifymoney.ledgersync.parse.ParsedTxn;
import in.simplifymoney.ledgersync.parse.Parsers;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParserRegressionTest {
    private static final Parsers PARSERS = new Parsers();
    private static final String ICICI_V2 =
            "ICICI Bank Acct XX1234 Dr INR 5 on 23-Jul-2026 18:41; "
                    + "UPI/BARBER ref no 154245459403. BalAvl Rs 52,841.30";
    private static final String EMAIL = """
            Date: Wed, 01 Jul 2026 03:32:00 +0000
            Subject: Transaction alert on your account

            Dear Customer,

            Your account ending 1234 has been credited with INR 45,000.
            Merchant / Remarks: SALARY CREDIT
            Transaction reference: 1597155421

            This is a system generated email.
            """;

    private static RawMessage raw(String channel, String sender, String body) {
        return new RawMessage("upload-id", channel, sender,
                OffsetDateTime.parse("2026-08-15T20:00:00+05:30"), "device-id", body);
    }

    @Test
    void readsIciciDrAndCrAndBankTime() {
        ParsedTxn t = PARSERS.parse(raw("sms", "VM-ICICIB-T", ICICI_V2)).orElseThrow();
        assertEquals("1234", t.accountLast4());
        assertEquals(Direction.DEBIT, t.direction());
        assertEquals(new BigDecimal("5.00"), t.amount());
        assertEquals(new BigDecimal("52841.30"), t.statedBalance());
        assertEquals("UPI/BARBER", t.merchant());
        assertEquals("upload-id", t.sourceMessageId());
        assertEquals(OffsetDateTime.parse("2026-07-23T18:41:00+05:30"), t.occurredAt());
        assertEquals(Direction.CREDIT, PARSERS.parse(raw("sms", "VM-ICICIB-T",
                ICICI_V2.replace(" Dr ", " Cr "))).orElseThrow().direction());
    }

    @Test
    void emailUsesBankHeaderTimeAndSupportsBothSenders() {
        for (String sender : new String[]{"alerts@hdfcbank.net", "alerts@icicibank.com"}) {
            ParsedTxn t = PARSERS.parse(raw("email", sender, EMAIL)).orElseThrow();
            assertEquals("1234", t.accountLast4());
            assertEquals(Direction.CREDIT, t.direction());
            assertEquals(new BigDecimal("45000.00"), t.amount());
            assertEquals(OffsetDateTime.parse("2026-07-01T09:02:00+05:30"), t.occurredAt());
            assertNull(t.statedBalance());
            assertEquals("SALARY CREDIT", t.merchant());
            assertEquals("upload-id", t.sourceMessageId());
        }
        assertEquals(Direction.DEBIT, PARSERS.parse(raw("email", "alerts@hdfcbank.net",
                EMAIL.replace("credited", "debited").replace("\n", "\r\n"))).orElseThrow().direction());
    }

    @Test
    void ignoresUnknownSendersAndNonTransactions() {
        assertTrue(PARSERS.parse(raw("email", "alerts@hdfcbank.net.evil.test", EMAIL)).isEmpty());
        assertTrue(PARSERS.parse(raw("email", "alerts@hdfcbank.net",
                EMAIL.replace("Transaction alert on your account", "Loan offer"))).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "VK-ICICIB", ICICI_V2)).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "VM-ICICIB-T",
                "Get a pre-approved Personal Loan of upto Rs.5,00,000 at 10.5% p.a.")).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "E-mandate! Rs.649.00 will be deducted from your HDFC Bank A/c XX1234 "
                        + "on 22-07-26 at 06:15 for NETFLIX. Avl Bal: Rs.46,868.04")).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "123456 is your OTP for txn of Rs.5160.00 on HDFC Bank Card.")).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "Avl Bal in a/c **1234 is Rs.50,862.08 as on 11-07-26.")).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "Warning: Rs.5 debited from a/c **1234 on 04-07-26 at 07:19 to SHOP.")).isEmpty());
    }

    @Test
    void rejectsInvalidDateZeroAndMalformedPrecision() {
        assertTrue(PARSERS.parse(raw("sms", "VM-ICICIB-T",
                ICICI_V2.replace("23-Jul", "31-Apr"))).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "VM-ICICIB-T",
                ICICI_V2.replace("INR 5 on", "INR 0 on"))).isEmpty());
        assertTrue(PARSERS.parse(raw("sms", "VM-ICICIB-T",
                ICICI_V2.replace("INR 5 on", "INR 5.123 on"))).isEmpty());
    }

    @Test
    void preservesLegacyIciciAndHdfcFormats() {
        assertEquals(new BigDecimal("25.00"), PARSERS.parse(raw("sms", "VM-ICICIB-T",
                "Dear Customer, Acct XX1234 is debited with Rs.25 on 04/07/2026 07:54. "
                        + "Info: UPI/STATIONERY. Avl Bal Rs.49,857.25 -ICICI Bank")).orElseThrow().amount());
        assertEquals(new BigDecimal("5.00"), PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "Rs.5 debited from a/c **1234 on 04-07-26 at 07:19 to UPI/WATER CAN. "
                        + "Avl Bal: Rs.92,213.10.")).orElseThrow().amount());
        assertEquals(new BigDecimal("675.67"), PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "Sent INR675.67\nTo: IRCTC\nOn: 23 Jul 26 22:16\nA/c: XX1234\n"
                        + "Available Balance: INR 45679.37\n-HDFC Bank")).orElseThrow().amount());
        assertEquals("4321", PARSERS.parse(raw("sms", "AD-HDFCBK-S",
                "Rs 1,249.99 spent on HDFC Bank Card x4321 at BLINKIT on 03-07-26 11:51. "
                        + "Avl Limit: Rs.196,250.03. Not you? Call 18002586161")).orElseThrow().accountLast4());
    }
}
