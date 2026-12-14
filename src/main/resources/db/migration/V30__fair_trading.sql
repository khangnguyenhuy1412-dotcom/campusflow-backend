-- ==============================================================================
-- V30__fair_trading.sql
-- 1) Phí ship do người nhận trả cho shipper: bỏ phí ship khỏi giao dịch; người bán bật "có thể gửi ship"
--    trên từng tin đăng, và có thể chỉ nhận người mua thanh toán trước.
-- 2) Chống đặt hàng/đăng tin để phá: hạn thanh toán, nhắc và tự hủy giao dịch bỏ dở, ghi nhận
--    "lượt bùng" (hủy sau khi chốt, quá hạn, bị ban quản trị xác nhận) và tạm khóa giao dịch.
-- 3) Ban quản trị chia tiền khi xử lý khiếu nại (hoàn một phần cho người mua).
-- ==============================================================================

ALTER TABLE items
    ADD COLUMN shipping_available BOOLEAN NOT NULL DEFAULT FALSE AFTER location,
    -- Người mua phải thanh toán online trong hạn sau khi được chấp nhận, kể cả khi gặp trực tiếp
    ADD COLUMN prepaid_only BOOLEAN NOT NULL DEFAULT FALSE AFTER shipping_available;

ALTER TABLE exchange_requests
    DROP COLUMN shipping_fee,
    ADD COLUMN accepted_at TIMESTAMP NULL AFTER status,
    -- Hạn thanh toán (giao qua ship hoặc tin "thanh toán trước"); quá hạn thì giao dịch tự hủy
    ADD COLUMN pay_by TIMESTAMP NULL AFTER accepted_at,
    -- Đã nhắc hai bên vì giao dịch gặp trực tiếp bị bỏ dở quá lâu
    ADD COLUMN stale_reminded_at TIMESTAMP NULL AFTER pay_by,
    ADD INDEX idx_exchange_requests_pay_by (status, pay_by),
    ADD INDEX idx_exchange_requests_accepted (status, accepted_at);

UPDATE exchange_requests SET accepted_at = updated_at WHERE status IN ('ACCEPTED', 'COMPLETED');

ALTER TABLE payments
    -- Phần hoàn cho người mua khi ban quản trị chia tiền; NULL = hoàn toàn bộ (nếu hoàn)
    ADD COLUMN refund_amount DECIMAL(12, 2) NULL AFTER paid_amount,
    ADD COLUMN refund_reference VARCHAR(100) NULL AFTER payout_at,
    ADD COLUMN refunded_at TIMESTAMP NULL AFTER refund_reference;

ALTER TABLE users
    -- Tạm khóa gửi yêu cầu, chấp nhận giao dịch và đăng tin (do bùng nhiều lần hoặc ban quản trị quyết định)
    ADD COLUMN trading_blocked_until TIMESTAMP NULL AFTER ban_reason;

-- Mỗi lần một người làm hỏng giao dịch: hủy sau khi đã chốt, quá hạn thanh toán/gửi hàng,
-- hoặc ban quản trị xác nhận (không đến hẹn, cố tình phá, khiếu nại sai...). Cảnh cáo được ghi nhưng không tính.
CREATE TABLE deal_strikes (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id             BIGINT       NOT NULL,
    exchange_request_id BIGINT       NULL,
    kind                VARCHAR(40)  NOT NULL,
    counts              BOOLEAN      NOT NULL DEFAULT TRUE,
    note                VARCHAR(500) NULL,
    created_by          BIGINT       NULL,
    -- Ban quản trị bỏ lượt bùng ghi nhầm (vẫn giữ lại để minh bạch)
    pardoned_at         TIMESTAMP    NULL,
    pardoned_by         BIGINT       NULL,
    created_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_deal_strikes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_deal_strikes_exchange FOREIGN KEY (exchange_request_id) REFERENCES exchange_requests (id),
    CONSTRAINT fk_deal_strikes_created_by FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT fk_deal_strikes_pardoned_by FOREIGN KEY (pardoned_by) REFERENCES users (id),
    INDEX idx_deal_strikes_user (user_id, created_at)
);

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
                     'EXCHANGE_STALE', 'DEAL_STRIKE', 'ACCOUNT_WARNING') NOT NULL;
