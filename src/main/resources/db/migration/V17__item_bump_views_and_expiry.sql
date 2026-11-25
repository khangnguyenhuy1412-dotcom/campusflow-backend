-- ==============================================================================
-- V17__item_bump_views_and_expiry.sql: Đẩy tin, đếm lượt xem và tự ẩn tin quá cũ
-- ==============================================================================

-- bumped_at: thời điểm tin được "làm mới" (đăng, đẩy tin, hiện lại); sắp xếp "mới nhất" dùng cột này.
-- view_count: số lượt xem trang chi tiết (mỗi người/IP được tính tối đa 1 lần mỗi giờ).
ALTER TABLE items
    ADD COLUMN bumped_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP AFTER location,
    ADD COLUMN view_count INT NOT NULL DEFAULT 0 AFTER bumped_at;

UPDATE items SET bumped_at = created_at WHERE created_at IS NOT NULL;

ALTER TABLE items
    ADD INDEX idx_items_status_bumped (status, bumped_at);

-- Thông báo khi tin tự ẩn vì quá lâu không được làm mới
ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED') NOT NULL;
