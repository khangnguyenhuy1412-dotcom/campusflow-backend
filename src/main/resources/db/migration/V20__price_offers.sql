-- ==============================================================================
-- V20__price_offers.sql: Trả giá có cấu trúc cho tin BÁN
-- Người mua đề nghị giá khi gửi yêu cầu; hai bên trả giá qua lại (tối đa 10 lượt);
-- khi chấp nhận, giá chốt (agreed_price) được dùng cho thanh toán.
-- ==============================================================================

ALTER TABLE exchange_requests
    ADD COLUMN offer_price DECIMAL(12, 2) NULL AFTER message,
    ADD COLUMN offer_by ENUM('REQUESTER', 'OWNER') NULL AFTER offer_price,
    ADD COLUMN agreed_price DECIMAL(12, 2) NULL AFTER offer_by;

CREATE TABLE IF NOT EXISTS price_offers (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    exchange_request_id BIGINT NOT NULL,
    by_owner BOOLEAN NOT NULL,
    amount DECIMAL(12, 2) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_price_offers_exchange FOREIGN KEY (exchange_request_id) REFERENCES exchange_requests (id) ON DELETE CASCADE,
    INDEX idx_price_offers_exchange (exchange_request_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER') NOT NULL;
