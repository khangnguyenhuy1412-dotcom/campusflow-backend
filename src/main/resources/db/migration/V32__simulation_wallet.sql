-- Sandbox only. No references to payments, rewards or real banking credentials.
CREATE TABLE sim_wallets (
    user_id BIGINT PRIMARY KEY,
    preferred_bank BIGINT,
    available BIGINT NOT NULL DEFAULT 0,
    held BIGINT NOT NULL DEFAULT 0,
    funded BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK (available >= 0 AND held >= 0 AND available + held <= 500000),
    FOREIGN KEY (user_id) REFERENCES users(id)
);

CREATE TABLE sim_banks (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    bank VARCHAR(40) NOT NULL,
    account_no VARCHAR(16) NOT NULL,
    holder VARCHAR(100) NOT NULL,
    UNIQUE (user_id, bank, account_no),
    FOREIGN KEY (user_id) REFERENCES sim_wallets(user_id)
);

CREATE TABLE sim_withdrawals (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    request_key CHAR(36) NOT NULL,
    amount BIGINT NOT NULL CHECK (amount BETWEEN 1 AND 500000),
    bank_id BIGINT NOT NULL,
    destination VARCHAR(180) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    operator_id BIGINT,
    reference_no VARCHAR(40) UNIQUE,
    note VARCHAR(240),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (user_id, request_key),
    INDEX (status, id),
    FOREIGN KEY (user_id) REFERENCES sim_wallets(user_id)
);

CREATE TABLE sim_wallet_events (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    withdrawal_id BIGINT,
    action VARCHAR(32) NOT NULL,
    available_delta BIGINT NOT NULL,
    held_delta BIGINT NOT NULL,
    available_after BIGINT NOT NULL,
    held_after BIGINT NOT NULL,
    detail VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (withdrawal_id, action),
    INDEX (user_id, id),
    FOREIGN KEY (user_id) REFERENCES sim_wallets(user_id),
    FOREIGN KEY (withdrawal_id) REFERENCES sim_withdrawals(id)
);
