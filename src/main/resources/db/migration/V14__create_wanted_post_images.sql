-- ==============================================================================
-- V14__create_wanted_post_images.sql: Ảnh minh họa cho tin "Cần tìm" (vd: bìa giáo trình cần tìm)
-- ==============================================================================

CREATE TABLE IF NOT EXISTS wanted_post_images (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    wanted_post_id BIGINT NOT NULL,
    image_url VARCHAR(500) NOT NULL,
    thumbnail_url VARCHAR(500) NULL,
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_wanted_post_images_post FOREIGN KEY (wanted_post_id) REFERENCES wanted_posts (id) ON DELETE CASCADE,
    INDEX idx_wanted_post_images_post (wanted_post_id, sort_order)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
