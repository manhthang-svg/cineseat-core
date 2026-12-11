ALTER TABLE payments
    ADD COLUMN txn_ref VARCHAR(64) NULL,
    ADD COLUMN provider_response_code VARCHAR(10) NULL,
    ADD CONSTRAINT uk_payments_txn_ref UNIQUE (txn_ref);
