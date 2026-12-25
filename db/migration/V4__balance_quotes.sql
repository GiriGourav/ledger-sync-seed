CREATE TABLE IF NOT EXISTS balance_quotes (
    message_id VARCHAR(500) PRIMARY KEY,
    amount DECIMAL(18,2) NOT NULL
);
