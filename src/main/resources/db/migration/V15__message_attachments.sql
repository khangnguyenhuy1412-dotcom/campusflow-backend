-- ==============================================================================
-- V15__message_attachments.sql: Gửi kèm 1 ảnh hoặc 1 video trong chat và ticket hỗ trợ
-- (vd: ảnh chụp món đồ bị lỗi, video quay lúc giao nhận để làm bằng chứng khi khiếu nại)
-- ==============================================================================

ALTER TABLE messages
    ADD COLUMN attachment_url VARCHAR(500) NULL AFTER content,
    ADD COLUMN attachment_type ENUM('IMAGE', 'VIDEO') NULL AFTER attachment_url;

ALTER TABLE support_messages
    ADD COLUMN attachment_url VARCHAR(500) NULL AFTER content,
    ADD COLUMN attachment_type ENUM('IMAGE', 'VIDEO') NULL AFTER attachment_url;
