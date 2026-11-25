-- ==============================================================================
-- V18__create_payments.sql: Thanh toán trực tuyến cho tin BÁN (mô hình giữ tiền trung gian)
-- Người mua trả tiền sau khi người bán chấp nhận yêu cầu; tiền được giữ đến khi bàn giao
-- (SETTLED = chuyển cho người bán) hoặc hoàn lại nếu giao dịch bị hủy (REFUNDED).
-- Bản đồ án dùng cổng thanh toán GIẢ LẬP (provider = MOCK), không thu tiền thật.
-- ==============================================================================

CREATE TABLE IF NOT EXISTS payments (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    exchange_request_id BIGINT NOT NULL,
    payer_id BIGINT NOT NULL,
    payee_id BIGINT NOT NULL,
    amount DECIMAL(12, 2) NOT NULL,
    provider ENUM('MOCK') NOT NULL,
    status ENUM('PENDING', 'PAID', 'SETTLED', 'REFUNDED', 'FAILED', 'EXPIRED') NOT NULL DEFAULT 'PENDING',
    -- Mã giao dịch gửi sang cổng thanh toán (ngẫu nhiên, không đoán được)
    txn_ref VARCHAR(40) NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    paid_at TIMESTAMP NULL,
    closed_at TIMESTAMP NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_payments_txn_ref UNIQUE (txn_ref),
    CONSTRAINT fk_payments_exchange FOREIGN KEY (exchange_request_id) REFERENCES exchange_requests (id) ON DELETE CASCADE,
    CONSTRAINT fk_payments_payer FOREIGN KEY (payer_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_payments_payee FOREIGN KEY (payee_id) REFERENCES users (id) ON DELETE CASCADE,
    INDEX idx_payments_exchange_status (exchange_request_id, status),
    INDEX idx_payments_payer_created (payer_id, created_at),
    INDEX idx_payments_payee_created (payee_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
