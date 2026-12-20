-- Gifts admins add to the Campus Points store (a voucher, a book, cash...). A student redeems one,
-- the points are held at once, and an admin takes the request up, contacts the student through a
-- support ticket, hands the gift over and marks it delivered. Rejected or cancelled requests give
-- the points (and the stock) back. Gifts are never deleted, only disabled, so history stays readable.
CREATE TABLE reward_gifts (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    name           VARCHAR(100) NOT NULL,
    description    VARCHAR(500) NULL,
    cost           INT          NOT NULL,
    -- NULL: unlimited
    stock          INT          NULL,
    -- How many a student may redeem per 30 days
    per_user_limit INT          NOT NULL DEFAULT 1,
    -- Distinct people the student must have finished verified deals with (anti-farming)
    min_partners   INT          NOT NULL DEFAULT 3,
    enabled        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_by     BIGINT       NOT NULL,
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT chk_gift_cost CHECK (cost BETWEEN 1 AND 1000000),
    CONSTRAINT chk_gift_stock CHECK (stock IS NULL OR stock >= 0),
    CONSTRAINT chk_gift_limit CHECK (per_user_limit BETWEEN 1 AND 100),
    CONSTRAINT chk_gift_partners CHECK (min_partners BETWEEN 1 AND 100),
    CONSTRAINT fk_gift_creator FOREIGN KEY (created_by) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE reward_redemptions (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    gift_id      BIGINT       NOT NULL,
    user_id      BIGINT       NOT NULL,
    -- Price paid, kept even if the admin changes the gift later
    cost         INT          NOT NULL,
    request_key  CHAR(36)     NOT NULL,
    -- PENDING -> PROCESSING -> DELIVERED, or REJECTED (staff) / CANCELLED (student, while PENDING)
    status       VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    -- What the student wants the admin to know (size, preferred contact time...)
    user_note    VARCHAR(300) NULL,
    admin_note   VARCHAR(300) NULL,
    handled_by   BIGINT       NULL,
    ticket_id    BIGINT       NULL,
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT uq_redemption_key UNIQUE (user_id, request_key),
    CONSTRAINT fk_redemption_gift FOREIGN KEY (gift_id) REFERENCES reward_gifts (id),
    CONSTRAINT fk_redemption_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_redemption_staff FOREIGN KEY (handled_by) REFERENCES users (id),
    CONSTRAINT fk_redemption_ticket FOREIGN KEY (ticket_id) REFERENCES support_tickets (id),
    INDEX idx_redemption_status (status, id),
    INDEX idx_redemption_user (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER', 'FOLLOWED_SELLER_LISTED',
                     'DISPUTE_OPENED', 'DISPUTE_RESPONDED', 'DISPUTE_RESOLVED',
                     'URGENT_RESPONSE', 'URGENT_HELPER_CHOSEN',
                     'EXCHANGE_DELIVERED', 'EXCHANGE_NOT_RECEIVED',
                     'PAYMENT_RECEIVED', 'PAYMENT_REFUND_PENDING', 'PAYOUT_SENT', 'EXCHANGE_SHIPPED',
                     'EXCHANGE_STALE', 'DEAL_STRIKE', 'ACCOUNT_WARNING',
                     'REVIEW_UPDATED', 'REVIEW_MESSAGE',
                     'EXCHANGE_RETURN', 'PAYOUT_ACCOUNT_CHANGED',
                     'WALLET_CREDITED', 'WITHDRAWAL_UPDATED',
                     'GIFT_REDEMPTION_UPDATED') NOT NULL;
