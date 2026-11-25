-- ==============================================================================
-- V21__meetups.sql: Điểm hẹn an toàn trong trường + lịch hẹn bàn giao
-- Sau khi yêu cầu được chấp nhận, một bên đề xuất địa điểm + giờ, bên kia xác nhận;
-- hệ thống nhắc cả hai khoảng 1 giờ trước giờ hẹn, rồi hai bên quét mã QR bàn giao.
-- ==============================================================================

CREATE TABLE IF NOT EXISTS meetup_spots (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    university_id BIGINT NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(300) NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_meetup_spots_university FOREIGN KEY (university_id) REFERENCES universities (id) ON DELETE CASCADE,
    CONSTRAINT uq_meetup_spots_name UNIQUE (university_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS meetups (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    exchange_request_id BIGINT NOT NULL,
    spot_id BIGINT NULL,
    -- Khi hai bên chọn chỗ khác ngoài danh sách điểm hẹn của trường
    custom_place VARCHAR(200) NULL,
    meet_at TIMESTAMP NOT NULL,
    proposed_by ENUM('REQUESTER', 'OWNER') NOT NULL,
    status ENUM('PROPOSED', 'CONFIRMED') NOT NULL DEFAULT 'PROPOSED',
    reminder_sent BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT uq_meetups_exchange UNIQUE (exchange_request_id),
    CONSTRAINT fk_meetups_exchange FOREIGN KEY (exchange_request_id) REFERENCES exchange_requests (id) ON DELETE CASCADE,
    CONSTRAINT fk_meetups_spot FOREIGN KEY (spot_id) REFERENCES meetup_spots (id) ON DELETE SET NULL,
    INDEX idx_meetups_reminder (status, reminder_sent, meet_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER') NOT NULL;

-- Điểm hẹn mẫu cho trường đã có sẵn trong dữ liệu (ĐH Khoa học Tự nhiên)
INSERT INTO meetup_spots (university_id, name, description)
SELECT id, 'Cổng chính (Nguyễn Văn Cừ)', 'Trước bảng tên trường, có bảo vệ trực' FROM universities WHERE email_domain = 'hcmus.edu.vn';
INSERT INTO meetup_spots (university_id, name, description)
SELECT id, 'Thư viện tầng trệt', 'Sảnh trước quầy mượn trả sách' FROM universities WHERE email_domain = 'hcmus.edu.vn';
INSERT INTO meetup_spots (university_id, name, description)
SELECT id, 'Căn-tin', 'Khu bàn gần quầy nước' FROM universities WHERE email_domain = 'hcmus.edu.vn';
INSERT INTO meetup_spots (university_id, name, description)
SELECT id, 'Nhà xe sinh viên', 'Lối ra cổng phụ' FROM universities WHERE email_domain = 'hcmus.edu.vn';
