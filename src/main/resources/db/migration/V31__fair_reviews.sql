-- ==============================================================================
-- V31__fair_reviews.sql: đánh giá công bằng cho cả người mua lẫn người bán
-- 1) Trọng số theo loại giao dịch: qua CampusFlow (có dòng tiền thật, khó làm giả) nặng hơn gặp trực tiếp.
-- 2) Đánh giá 1-2 sao phải có lý do; hệ thống gắn cờ "nghi trả đũa" và "mâu thuẫn với giao dịch" cho ban quản trị.
-- 3) Người viết sửa được đánh giá (30 ngày, tối đa 2 lần, lưu lịch sử), đánh dấu "đã giải quyết".
-- 4) Hai bên trao đổi riêng về một đánh giá; nhờ ban quản trị hòa giải (kể cả báo bị đòi tiền để sửa đánh giá).
-- ==============================================================================

ALTER TABLE reviews
    -- VIA_CAMPUSFLOW: thanh toán qua CampusFlow và người nhận xác nhận; IN_PERSON: gặp trực tiếp, người nhận xác nhận;
    -- UNCONFIRMED: tự hoàn tất vì người nhận không phản hồi
    ADD COLUMN deal_kind ENUM('VIA_CAMPUSFLOW', 'IN_PERSON', 'UNCONFIRMED') NOT NULL DEFAULT 'IN_PERSON' AFTER comment,
    ADD COLUMN low_rating_reason ENUM('NO_SHOW', 'NOT_AS_DESCRIBED', 'DAMAGED_OR_FAKE', 'UNRESPONSIVE', 'RUDE',
                                      'PAYMENT_ISSUE', 'OTHER') NULL AFTER deal_kind,
    ADD COLUMN edit_count INT NOT NULL DEFAULT 0 AFTER hidden,
    ADD COLUMN edited_at TIMESTAMP NULL AFTER edit_count,
    -- Người viết xác nhận vấn đề đã được giải quyết (sau đó chỉ được nâng sao)
    ADD COLUMN resolved_at TIMESTAMP NULL AFTER edited_at,
    -- Một bên đã nhờ ban quản trị hòa giải và báo cáo còn mở
    ADD COLUMN under_review BOOLEAN NOT NULL DEFAULT FALSE AFTER resolved_at,
    -- Ban quản trị giảm trọng số thay vì ẩn hẳn
    ADD COLUMN weight_reduced BOOLEAN NOT NULL DEFAULT FALSE AFTER under_review,
    ADD COLUMN suspected_retaliation BOOLEAN NOT NULL DEFAULT FALSE AFTER weight_reduced,
    ADD COLUMN contradicts_deal BOOLEAN NOT NULL DEFAULT FALSE AFTER suspected_retaliation;

UPDATE reviews r JOIN exchange_requests e ON e.id = r.exchange_request_id
SET r.deal_kind = CASE
    WHEN e.receiver_confirmed AND e.paid_at IS NOT NULL THEN 'VIA_CAMPUSFLOW'
    WHEN e.receiver_confirmed THEN 'IN_PERSON'
    ELSE 'UNCONFIRMED' END;

-- Lịch sử sửa đánh giá: ban quản trị luôn thấy bản gốc
CREATE TABLE IF NOT EXISTS review_edits (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    review_id BIGINT NOT NULL,
    old_rating INT NOT NULL,
    new_rating INT NOT NULL,
    old_comment VARCHAR(1000) NULL,
    edited_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_review_edits_review FOREIGN KEY (review_id) REFERENCES reviews (id) ON DELETE CASCADE,
    INDEX idx_review_edits_review (review_id, id)
);

-- Trao đổi riêng giữa người viết và người được đánh giá về một đánh giá
CREATE TABLE IF NOT EXISTS review_messages (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    review_id BIGINT NOT NULL,
    sender_id BIGINT NOT NULL,
    content VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_review_messages_review FOREIGN KEY (review_id) REFERENCES reviews (id) ON DELETE CASCADE,
    CONSTRAINT fk_review_messages_sender FOREIGN KEY (sender_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_review_messages_review (review_id, id)
);

ALTER TABLE reports
    MODIFY reason ENUM('SCAM', 'PROHIBITED_ITEM', 'INAPPROPRIATE', 'SPAM', 'HARASSMENT', 'COUNTERFEIT', 'OTHER',
                       'FALSE_REVIEW', 'REVIEW_EXTORTION') NOT NULL;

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
                     'REVIEW_UPDATED', 'REVIEW_MESSAGE') NOT NULL;
