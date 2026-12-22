-- smartbank: initial schema.
-- Flyway applies this once to an empty database. A later change is a new file
-- (V2__..., V3__...), never an edit to this one.

CREATE TABLE customers (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    full_name     VARCHAR(100) NOT NULL,
    email         VARCHAR(254) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_customers_email UNIQUE (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE accounts (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    account_number VARCHAR(12)   NOT NULL,
    customer_id    BIGINT        NOT NULL,
    type           VARCHAR(20)   NOT NULL,
    status         VARCHAR(20)   NOT NULL,
    balance        DECIMAL(19,2) NOT NULL,
    currency       VARCHAR(3)    NOT NULL,
    version        BIGINT        NOT NULL,
    created_at     DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_accounts_number UNIQUE (account_number),
    CONSTRAINT fk_accounts_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    -- Last line of defence: even a bug in Java cannot leave a negative balance.
    CONSTRAINT ck_accounts_balance_not_negative CHECK (balance >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One row per money movement. Rows are only ever inserted, never updated or deleted,
-- so the history of an account can always be rebuilt from this table.
CREATE TABLE ledger_entries (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    account_id    BIGINT        NOT NULL,
    entry_type    VARCHAR(10)   NOT NULL,
    amount        DECIMAL(19,2) NOT NULL,
    balance_after DECIMAL(19,2) NOT NULL,
    description   VARCHAR(200)  NOT NULL,
    created_at    DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_ledger_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT ck_ledger_amount_positive CHECK (amount > 0),
    -- Serves the statement query: WHERE account_id = ? AND created_at in a range,
    -- ORDER BY created_at. It also backs the foreign key.
    INDEX idx_ledger_account_created (account_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
