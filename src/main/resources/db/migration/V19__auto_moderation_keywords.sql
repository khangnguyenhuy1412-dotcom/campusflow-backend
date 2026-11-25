-- ==============================================================================
-- V19__auto_moderation_keywords.sql: Tự động lọc từ khóa cấm / dấu hiệu lừa đảo
-- BLOCK: chặn ngay khi đăng (nội dung rõ ràng vi phạm).
-- FLAG : vẫn cho đăng nhưng hệ thống tự tạo báo cáo để kiểm duyệt viên xem.
-- ==============================================================================

CREATE TABLE IF NOT EXISTS banned_keywords (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    -- Viết như người dùng hay gõ, có dấu; hệ thống tự chuẩn hóa khi so khớp
    phrase VARCHAR(100) NOT NULL,
    action ENUM('BLOCK', 'FLAG') NOT NULL,
    reason ENUM('SCAM', 'PROHIBITED_ITEM', 'INAPPROPRIATE', 'SPAM', 'HARASSMENT', 'OTHER') NOT NULL,
    created_by BIGINT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_banned_keywords_phrase UNIQUE (phrase),
    CONSTRAINT fk_banned_keywords_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Báo cáo do hệ thống tự tạo không có người báo cáo
ALTER TABLE reports
    MODIFY reporter_id BIGINT NULL,
    ADD COLUMN automatic BOOLEAN NOT NULL DEFAULT FALSE AFTER reporter_id;

-- Danh sách khởi tạo; quản trị viên chỉnh trong trang Quản trị > Từ khóa cấm
INSERT INTO banned_keywords (phrase, action, reason) VALUES
    ('ma túy', 'BLOCK', 'PROHIBITED_ITEM'),
    ('cần sa', 'BLOCK', 'PROHIBITED_ITEM'),
    ('thuốc lắc', 'BLOCK', 'PROHIBITED_ITEM'),
    ('bằng giả', 'BLOCK', 'PROHIBITED_ITEM'),
    ('làm bằng giả', 'BLOCK', 'PROHIBITED_ITEM'),
    ('bán đề thi', 'BLOCK', 'PROHIBITED_ITEM'),
    ('thi hộ', 'BLOCK', 'PROHIBITED_ITEM'),
    ('thi thuê', 'BLOCK', 'PROHIBITED_ITEM'),
    ('cá độ', 'BLOCK', 'PROHIBITED_ITEM'),
    ('súng thật', 'BLOCK', 'PROHIBITED_ITEM'),
    ('địt', 'BLOCK', 'INAPPROPRIATE'),
    ('lồn', 'BLOCK', 'INAPPROPRIATE'),
    ('cặc', 'BLOCK', 'INAPPROPRIATE'),
    ('chuyển khoản trước', 'FLAG', 'SCAM'),
    ('đặt cọc trước', 'FLAG', 'SCAM'),
    ('cọc trước', 'FLAG', 'SCAM'),
    ('việc nhẹ lương cao', 'FLAG', 'SCAM'),
    ('kiếm tiền online', 'FLAG', 'SCAM'),
    ('cho vay', 'FLAG', 'SCAM'),
    ('vay tiền', 'FLAG', 'SCAM'),
    ('lãi suất', 'FLAG', 'SCAM'),
    ('vũ khí', 'FLAG', 'PROHIBITED_ITEM'),
    ('học hộ', 'FLAG', 'PROHIBITED_ITEM');
