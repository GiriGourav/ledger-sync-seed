INC-2026-09-11: an amount regex required two decimal digits, causing whole-rupee transactions to be parsed as the available balance.
Reproduced the customer's ₹5 water-can debit as ₹92,213.10 and traced it to Amounts.java (original line 18).
Comparing all 522 uploads before and after the fix found 28 incorrectly priced upload rows (19 distinct account/time/direction/amount/merchant keys).
Updated the shared extractor to accept whole rupees, normalize to two decimals and reject quoted balances as the transaction amount.
The incident regression now returns ₹5.00 with the correct ₹92,213.10 balance; broader JUnit cases cover whole rupees, separators, precision and balance-only messages.
