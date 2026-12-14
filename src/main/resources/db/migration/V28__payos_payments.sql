-- ==============================================================================
-- V28__payos_payments.sql: Thanh toán tiền thật qua payOS (chuyển khoản VietQR)
-- Tiền người mua chuyển vào tài khoản của nền tảng và được giữ đến khi bàn giao. Với tiền thật,
-- hệ thống không tự chuyển hay hoàn tiền: bàn giao xong thì chờ admin chi cho người bán
-- (RELEASE_PENDING), giao dịch hủy sau khi đã trả thì chờ admin hoàn tiền (REFUND_PENDING).
-- ==============================================================================

ALTER TABLE payments
    MODIFY provider ENUM('MOCK', 'PAYOS') NOT NULL,
    MODIFY status ENUM('PENDING', 'PAID', 'RELEASE_PENDING', 'SETTLED', 'REFUND_PENDING', 'REFUNDED', 'FAILED', 'EXPIRED')
        NOT NULL DEFAULT 'PENDING',
    -- Mã đơn gửi sang payOS (số, duy nhất trong kênh thanh toán); NULL với cổng giả lập
    ADD COLUMN order_code BIGINT NULL AFTER txn_ref,
    ADD COLUMN gateway_link_id VARCHAR(64) NULL AFTER order_code,
    ADD COLUMN checkout_url VARCHAR(500) NULL AFTER gateway_link_id,
    -- Số tiền thực nhận và mã giao dịch ngân hàng, do payOS báo về
    ADD COLUMN paid_amount DECIMAL(12, 2) NULL AFTER paid_at,
    ADD COLUMN gateway_reference VARCHAR(100) NULL AFTER paid_amount,
    -- Lý do tiền đang chờ admin xử lý (lệch số tiền, trả sau khi giao dịch đã hủy...)
    ADD COLUMN note VARCHAR(255) NULL AFTER gateway_reference,
    ADD CONSTRAINT uq_payments_order_code UNIQUE (order_code),
    ADD INDEX idx_payments_status (status);

-- Các lần thanh toán giả lập cũ: trang "ngân hàng" giả lập nằm trong web app
UPDATE payments SET checkout_url = CONCAT('/payments/', txn_ref) WHERE provider = 'MOCK';
