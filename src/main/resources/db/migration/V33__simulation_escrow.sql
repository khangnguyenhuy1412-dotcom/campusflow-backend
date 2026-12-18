-- Only explicitly enrolled simulated payments can produce a wallet entry.
ALTER TABLE sim_wallets DROP CHECK sim_wallets_chk_1,
    ADD CONSTRAINT ck_sim_balance CHECK (available >= 0 AND held >= 0);
ALTER TABLE sim_withdrawals DROP CHECK sim_withdrawals_chk_1,
    ADD CONSTRAINT ck_sim_amount CHECK (amount BETWEEN 1 AND 9007199254740991);

CREATE TABLE sim_escrows (
    payment_id BIGINT PRIMARY KEY,
    state VARCHAR(24) NOT NULL,
    receipt_id BIGINT,
    reported_at TIMESTAMP(6),
    checked_by BIGINT,
    transfer_ref VARCHAR(40) UNIQUE,
    note VARCHAR(240),
    delivered_at TIMESTAMP(6),
    reminded_at TIMESTAMP(6),
    release_at TIMESTAMP(6),
    INDEX (state,release_at),
    INDEX (state,delivered_at),
    FOREIGN KEY (payment_id) REFERENCES payments(id),
    FOREIGN KEY (receipt_id) REFERENCES evidence_files(id)
);
CREATE TABLE sim_escrow_events (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    payment_id BIGINT NOT NULL,
    actor_id BIGINT,
    action VARCHAR(32) NOT NULL,
    detail VARCHAR(240),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (payment_id) REFERENCES sim_escrows(payment_id),
    INDEX (payment_id,id)
);
ALTER TABLE sim_wallet_events ADD COLUMN payment_id BIGINT UNIQUE,
    ADD FOREIGN KEY (payment_id) REFERENCES sim_escrows(payment_id);

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER', 'FOLLOWED_SELLER_LISTED',
                     'DISPUTE_OPENED', 'DISPUTE_RESPONDED', 'DISPUTE_RESOLVED',
                     'URGENT_RESPONSE', 'URGENT_HELPER_CHOSEN', 'ESCROW_UPDATED') NOT NULL;
