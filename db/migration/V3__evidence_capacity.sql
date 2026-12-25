-- A transaction can be evidenced by many re-uploads over time.
ALTER TABLE ledger ALTER COLUMN source_message_ids SET DATA TYPE VARCHAR(1000000);
