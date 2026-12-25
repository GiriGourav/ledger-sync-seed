# Decision log (working notes)

These decisions will be revisited as the implementation and hidden-corpus assumptions are tested.

1. **Retain the Java/Gradle seed rather than introduce a web framework.** The assignment is a CLI data pipeline with an existing parser interface and an offline verification script. A framework would add startup and dependency costs without helping the core parsing logic.
2. **Use exact decimal arithmetic and isolate the monetary fields.** The incident proved that requiring two decimal digits discarded whole-rupee transactions and fell through to the balance. The extractor accepts whole and fractional rupees, returns a scale-two BigDecimal, rejects unsupported precision, and does not treat a balance-only message as a transaction. No floating-point arithmetic or rounding.
3. **Recognize completed-transaction templates and supported senders, rather than searching arbitrary messages for currency.** The fixture includes loan offers, an advance mandate notice, OTPs, balance enquiries and phishing messages. All 479 matching uploads are parsed; 43 non-transaction uploads are skipped. An unfamiliar template is rejected rather than guessed. Sender metadata is an allowlist, not cryptographic authentication.
4. **Use the timestamp from the bank's text, not the upload timestamp.** SMS times are local IST; email Date headers carry offsets and are converted to IST. Strict date parsing rejects invalid calendar dates instead of silently rolling them to the end of the month.
