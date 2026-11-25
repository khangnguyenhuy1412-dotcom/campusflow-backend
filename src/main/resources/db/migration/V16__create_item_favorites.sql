-- ==============================================================================
-- V16__create_item_favorites.sql: Sinh viên lưu tin đăng yêu thích để xem lại sau
-- ==============================================================================

CREATE TABLE IF NOT EXISTS item_favorites (
    user_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, item_id),
    CONSTRAINT fk_item_favorites_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_item_favorites_item FOREIGN KEY (item_id) REFERENCES items (id) ON DELETE CASCADE,
    -- Đếm số người đã lưu một tin (thống kê cho người đăng)
    INDEX idx_item_favorites_item (item_id),
    INDEX idx_item_favorites_user_created (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
