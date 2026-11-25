-- ==============================================================================
-- V23__disputes_and_evidence.sql: Khiếu nại sau giao dịch (hàng giả, không đúng mô tả...)
-- và bằng chứng ảnh/video có dấu thời gian + mã băm SHA-256 cho cả người mua lẫn người bán.
-- ==============================================================================

-- Thời điểm bàn giao xong: hạn khiếu nại (3 ngày) tính từ mốc này
ALTER TABLE exchange_requests
    ADD COLUMN completed_at TIMESTAMP NULL AFTER handover_verified;
UPDATE exchange_requests SET completed_at = updated_at WHERE status = 'COMPLETED';

-- Lý do mới "Hàng giả / hàng nhái"
ALTER TABLE reports
    MODIFY reason ENUM('SCAM', 'PROHIBITED_ITEM', 'INAPPROPRIATE', 'SPAM', 'HARASSMENT', 'COUNTERFEIT', 'OTHER') NOT NULL;
ALTER TABLE banned_keywords
    MODIFY reason ENUM('SCAM', 'PROHIBITED_ITEM', 'INAPPROPRIATE', 'SPAM', 'HARASSMENT', 'COUNTERFEIT', 'OTHER') NOT NULL;

CREATE TABLE IF NOT EXISTS disputes (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    exchange_request_id BIGINT NOT NULL,
    reason ENUM('COUNTERFEIT', 'NOT_AS_DESCRIBED', 'DAMAGED', 'MISSING_PARTS', 'OTHER') NOT NULL,
    description VARCHAR(2000) NOT NULL,
    status ENUM('OPEN', 'RESOLVED_FOR_BUYER', 'RESOLVED_FOR_SELLER') NOT NULL DEFAULT 'OPEN',
    seller_response VARCHAR(2000) NULL,
    seller_responded_at TIMESTAMP NULL,
    resolution_note VARCHAR(1000) NULL,
    resolved_by BIGINT NULL,
    resolved_at TIMESTAMP NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_disputes_exchange UNIQUE (exchange_request_id),
    CONSTRAINT fk_disputes_exchange FOREIGN KEY (exchange_request_id) REFERENCES exchange_requests (id) ON DELETE CASCADE,
    CONSTRAINT fk_disputes_resolved_by FOREIGN KEY (resolved_by) REFERENCES users (id) ON DELETE SET NULL,
    INDEX idx_disputes_status_created (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Bằng chứng: gắn với một giao dịch (video đóng gói / bàn giao / mở hàng) hoặc một báo cáo vi phạm
CREATE TABLE IF NOT EXISTS evidence_files (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    exchange_request_id BIGINT NULL,
    report_id BIGINT NULL,
    uploaded_by BIGINT NOT NULL,
    url VARCHAR(500) NOT NULL,
    type ENUM('IMAGE', 'VIDEO') NOT NULL,
    -- SHA-256 của file gốc người dùng tải lên: chứng minh file không bị thay sau đó
    sha256 CHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    caption VARCHAR(300) NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_evidence_exchange FOREIGN KEY (exchange_request_id) REFERENCES exchange_requests (id) ON DELETE CASCADE,
    CONSTRAINT fk_evidence_report FOREIGN KEY (report_id) REFERENCES reports (id) ON DELETE CASCADE,
    CONSTRAINT fk_evidence_uploaded_by FOREIGN KEY (uploaded_by) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_evidence_exchange (exchange_request_id, id),
    INDEX idx_evidence_report (report_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER', 'FOLLOWED_SELLER_LISTED',
                     'DISPUTE_OPENED', 'DISPUTE_RESPONDED', 'DISPUTE_RESOLVED') NOT NULL;
