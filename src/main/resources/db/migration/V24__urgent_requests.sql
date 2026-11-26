-- ==============================================================================
-- V24__urgent_requests.sql: "Cần gấp ở trường" - nhờ giúp nhanh, tự hết hạn sau 30-120 phút
-- vd: "Cần mượn sạc laptop Dell ở thư viện ngay". Sinh viên cùng trường đang online được báo ngay.
-- ==============================================================================

CREATE TABLE IF NOT EXISTS urgent_requests (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    university_id BIGINT NOT NULL,
    spot_id BIGINT NULL,
    place_note VARCHAR(150) NULL,
    content VARCHAR(300) NOT NULL,
    status ENUM('OPEN', 'RESOLVED', 'CANCELLED') NOT NULL DEFAULT 'OPEN',
    expires_at TIMESTAMP NOT NULL,
    helper_id BIGINT NULL,
    resolved_at TIMESTAMP NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_urgent_requests_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_urgent_requests_university FOREIGN KEY (university_id) REFERENCES universities (id) ON DELETE CASCADE,
    CONSTRAINT fk_urgent_requests_spot FOREIGN KEY (spot_id) REFERENCES meetup_spots (id) ON DELETE SET NULL,
    CONSTRAINT fk_urgent_requests_helper FOREIGN KEY (helper_id) REFERENCES users (id) ON DELETE SET NULL,
    INDEX idx_urgent_requests_board (university_id, status, expires_at),
    INDEX idx_urgent_requests_user (user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS urgent_responses (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    message VARCHAR(300) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_urgent_responses_user UNIQUE (request_id, user_id),
    CONSTRAINT fk_urgent_responses_request FOREIGN KEY (request_id) REFERENCES urgent_requests (id) ON DELETE CASCADE,
    CONSTRAINT fk_urgent_responses_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER', 'FOLLOWED_SELLER_LISTED',
                     'DISPUTE_OPENED', 'DISPUTE_RESPONDED', 'DISPUTE_RESOLVED',
                     'URGENT_RESPONSE', 'URGENT_HELPER_CHOSEN') NOT NULL;
