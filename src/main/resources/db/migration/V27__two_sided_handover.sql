-- ==============================================================================
-- V27__two_sided_handover.sql: Xác nhận bàn giao từ hai phía, thay cho mã bàn giao (QR)
-- Người đưa đồ báo "Đã giao", người nhận bấm "Đã nhận được đồ" thì giao dịch mới hoàn tất.
-- Người nhận im lặng 3 ngày sau khi được báo đã giao thì hệ thống tự hoàn tất, trừ khi
-- người nhận đã báo "Chưa nhận được". Người đưa đồ không còn tự hoàn tất được một mình.
-- ==============================================================================

ALTER TABLE exchange_requests
    DROP COLUMN handover_code_hash,
    DROP COLUMN handover_code_expires_at,
    DROP COLUMN handover_attempts,
    RENAME COLUMN handover_verified TO receiver_confirmed,
    ADD COLUMN delivered_at TIMESTAMP NULL AFTER status,
    ADD COLUMN receiver_objected BOOLEAN NOT NULL DEFAULT FALSE AFTER delivered_at,
    ADD INDEX idx_exchange_requests_delivered (status, delivered_at);

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER', 'FOLLOWED_SELLER_LISTED',
                     'DISPUTE_OPENED', 'DISPUTE_RESPONDED', 'DISPUTE_RESOLVED',
                     'URGENT_RESPONSE', 'URGENT_HELPER_CHOSEN',
                     'EXCHANGE_DELIVERED', 'EXCHANGE_NOT_RECEIVED') NOT NULL;
