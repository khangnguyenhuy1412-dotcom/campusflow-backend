-- Bộ nhớ đệm cho nhận xét AI tại chỗ (an toàn món đồ, tóm tắt hồ sơ, phân loại báo cáo...).
-- Chỉ gọi lại AI khi dữ liệu đầu vào thay đổi (so sánh input_hash), để tiết kiệm chi phí.
CREATE TABLE IF NOT EXISTS ai_insights (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    kind VARCHAR(40) NOT NULL,
    subject_id BIGINT NOT NULL,
    input_hash CHAR(64) NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_ai_insights_subject UNIQUE (kind, subject_id)
);
