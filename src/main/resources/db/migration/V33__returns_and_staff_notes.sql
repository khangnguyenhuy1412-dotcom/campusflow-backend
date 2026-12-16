-- ==============================================================================
-- V33__returns_and_staff_notes.sql: Nhận hàng hoặc trả hàng, ghi chú nội bộ của ban quản trị
-- Khi nhận đồ, người mua chỉ còn 2 lựa chọn: NHẬN (tiền chuyển cho người bán) hoặc TRẢ (người mua
-- tự chịu phí gửi trả, người bán xác nhận đã nhận lại thì người mua được hoàn tiền). Không còn khiếu
-- nại sau khi đã nhận. Nếu hàng trả về không đúng, người bán báo vấn đề và ban quản trị so bằng chứng.
-- ==============================================================================

ALTER TABLE exchange_requests
    -- Người mua chọn trả hàng: lý do (để thống kê) và ghi chú
    ADD COLUMN return_requested_at  TIMESTAMP    NULL AFTER receiver_confirmed,
    ADD COLUMN return_reason        VARCHAR(30)  NULL AFTER return_requested_at,
    ADD COLUMN return_note          VARCHAR(500) NULL AFTER return_reason,
    -- Người mua đã gửi trả (ship: hãng và mã vận đơn; gặp mặt: đã trao lại tận tay)
    ADD COLUMN return_sent_at       TIMESTAMP    NULL AFTER return_note,
    ADD COLUMN return_carrier       VARCHAR(60)  NULL AFTER return_sent_at,
    ADD COLUMN return_tracking_code VARCHAR(60)  NULL AFTER return_carrier,
    -- Người bán báo hàng trả về không đúng: dừng tự hoàn tiền, chờ ban quản trị
    ADD COLUMN return_disputed_at   TIMESTAMP    NULL AFTER return_tracking_code,
    ADD INDEX idx_exchange_requests_return_sent (status, return_sent_at);

-- Ghi chú nội bộ về một người dùng; chỉ ban quản trị thấy, người dùng không được báo
CREATE TABLE user_staff_notes (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id    BIGINT        NOT NULL,
    author_id  BIGINT        NOT NULL,
    content    VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_user_staff_notes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_staff_notes_author FOREIGN KEY (author_id) REFERENCES users (id),
    INDEX idx_user_staff_notes_user (user_id, id)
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
                     'EXCHANGE_RETURN', 'PAYOUT_ACCOUNT_CHANGED') NOT NULL;
