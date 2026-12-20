-- ==============================================================================
-- V41__wallet.sql: Ví CampusFlow (tiền thật)
--  - Tiền người mua trả qua payOS vẫn được giữ như cũ. Khi giao dịch xong (không còn khiếu nại)
--    tiền được cộng vào ví người bán; tiền hoàn được cộng vào ví người mua.
--  - Tiền chỉ rời hệ thống qua lệnh rút: người dùng yêu cầu, admin chuyển khoản tay rồi ghi mã giao dịch.
--  - wallet_entries là sổ cái chỉ thêm, không sửa: mỗi thay đổi số dư ghi một dòng kèm số dư sau đó.
-- ==============================================================================

CREATE TABLE wallets (
    user_id BIGINT PRIMARY KEY,
    available BIGINT NOT NULL DEFAULT 0,
    held BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT ck_wallet_balance CHECK (available >= 0 AND held >= 0),
    CONSTRAINT fk_wallet_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE wallet_withdrawals (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    -- Chống gửi trùng: cùng một lần bấm "Rút" chỉ tạo một lệnh
    request_key CHAR(36) NOT NULL,
    amount BIGINT NOT NULL,
    -- Tài khoản nhận tại thời điểm yêu cầu (đổi tài khoản sau đó không đổi lệnh này)
    destination VARCHAR(200) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    operator_id BIGINT NULL,
    reference_no VARCHAR(40) NULL,
    note VARCHAR(240) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT ck_withdrawal_amount CHECK (amount > 0),
    CONSTRAINT uk_withdrawal_request UNIQUE (user_id, request_key),
    CONSTRAINT uk_withdrawal_reference UNIQUE (reference_no),
    CONSTRAINT fk_withdrawal_wallet FOREIGN KEY (user_id) REFERENCES wallets (user_id),
    CONSTRAINT fk_withdrawal_operator FOREIGN KEY (operator_id) REFERENCES users (id),
    INDEX idx_withdrawal_status (status, id),
    INDEX idx_withdrawal_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE wallet_entries (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    -- NULL: hệ thống (cộng tiền tự động)
    actor_id BIGINT NULL,
    payment_id BIGINT NULL,
    withdrawal_id BIGINT NULL,
    action VARCHAR(32) NOT NULL,
    available_delta BIGINT NOT NULL,
    held_delta BIGINT NOT NULL,
    available_after BIGINT NOT NULL,
    held_after BIGINT NOT NULL,
    detail VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    -- Một khoản thanh toán chỉ được cộng vào ví một lần cho mỗi loại (bán / hoàn)
    CONSTRAINT uk_entry_payment UNIQUE (payment_id, action),
    CONSTRAINT uk_entry_withdrawal UNIQUE (withdrawal_id, action),
    CONSTRAINT fk_entry_wallet FOREIGN KEY (user_id) REFERENCES wallets (user_id),
    CONSTRAINT fk_entry_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT fk_entry_withdrawal FOREIGN KEY (withdrawal_id) REFERENCES wallet_withdrawals (id),
    INDEX idx_entry_user (user_id, id)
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
                     'WALLET_CREDITED', 'WITHDRAWAL_UPDATED') NOT NULL;
