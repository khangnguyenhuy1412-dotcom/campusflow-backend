-- No backfill or automatic payout. Existing REVIEW/FROZEN rows enter the queue as unassigned.
CREATE TABLE sim_cases (
    payment_id BIGINT PRIMARY KEY,
    origin VARCHAR(16) NOT NULL,
    claimed_by BIGINT NOT NULL,
    stage VARCHAR(20) NOT NULL,
    buyer_waived BOOLEAN NOT NULL DEFAULT FALSE,
    seller_waived BOOLEAN NOT NULL DEFAULT FALSE,
    evidence_cutoff BIGINT,
    return_hash CHAR(64),
    return_until TIMESTAMP(6),
    attempts INT NOT NULL DEFAULT 0,
    decided_by BIGINT,
    decision_note VARCHAR(240),
    FOREIGN KEY (payment_id) REFERENCES sim_escrows(payment_id),
    FOREIGN KEY (claimed_by) REFERENCES users(id),
    FOREIGN KEY (decided_by) REFERENCES users(id),
    INDEX (stage)
);
