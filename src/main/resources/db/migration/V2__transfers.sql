-- Week 2: transfers between accounts.
-- A new file, not an edit to V1: V1 is already applied to every existing database.

CREATE TABLE transfers (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    -- Public identifier shown to customers; the numeric id stays internal.
    reference       VARCHAR(36)   NOT NULL,
    customer_id     BIGINT        NOT NULL,
    -- Sent by the client in the Idempotency-Key header. A retry with the same key
    -- must not move the money a second time.
    idempotency_key VARCHAR(64)   NOT NULL,
    from_account_id BIGINT        NOT NULL,
    to_account_id   BIGINT        NOT NULL,
    amount          DECIMAL(19,2) NOT NULL,
    note            VARCHAR(100)  NULL,
    created_at      DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_transfers_reference UNIQUE (reference),
    -- The database, not only Java, guarantees one transfer per key per customer:
    -- two concurrent requests with the same key cannot both be inserted.
    CONSTRAINT uk_transfers_idempotency UNIQUE (customer_id, idempotency_key),
    CONSTRAINT fk_transfers_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT fk_transfers_from FOREIGN KEY (from_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_transfers_to FOREIGN KEY (to_account_id) REFERENCES accounts (id),
    CONSTRAINT ck_transfers_amount_positive CHECK (amount > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Each transfer writes two ledger entries (a debit and a credit); both point to it.
-- Existing entries (opening deposits) have no transfer, so the column is nullable.
ALTER TABLE ledger_entries
    ADD COLUMN transfer_id BIGINT NULL,
    ADD CONSTRAINT fk_ledger_transfer FOREIGN KEY (transfer_id) REFERENCES transfers (id);
