-- ==============================================================================
-- V29__shipping_problems_payouts.sql
-- 1) Giao hàng qua đơn vị vận chuyển: người mua chọn ship và nhập địa chỉ, người bán báo phí ship
--    khi chấp nhận, người mua thanh toán online (giá + phí ship), người bán gửi hàng và nhập mã vận đơn.
-- 2) Báo vấn đề về một giao dịch: phiếu hỗ trợ gắn với giao dịch, kèm lý do.
-- 3) Tài khoản nhận tiền của người dùng và hàng chờ admin chi/hoàn tiền thủ công.
-- 4) QR thanh toán hiển thị ngay trong trang giao dịch.
-- ==============================================================================

ALTER TABLE exchange_requests
    ADD COLUMN delivery_method ENUM('MEETUP', 'SHIPPING') NOT NULL DEFAULT 'MEETUP' AFTER agreed_price,
    -- Người nhận, số điện thoại và địa chỉ; chỉ người bán của giao dịch (và admin khi xử lý) xem được
    ADD COLUMN shipping_address VARCHAR(500) NULL AFTER delivery_method,
    ADD COLUMN shipping_fee DECIMAL(12, 2) NULL AFTER shipping_address,
    -- Lúc tiền của người mua về (thanh toán online); người bán phải gửi hàng trong vài ngày sau đó
    ADD COLUMN paid_at TIMESTAMP NULL AFTER shipping_fee,
    ADD COLUMN shipped_at TIMESTAMP NULL AFTER paid_at,
    ADD COLUMN shipping_carrier VARCHAR(60) NULL AFTER shipped_at,
    ADD COLUMN tracking_code VARCHAR(60) NULL AFTER shipping_carrier,
    ADD INDEX idx_exchange_requests_ship_due (status, delivery_method, paid_at);

ALTER TABLE support_tickets
    ADD COLUMN related_exchange_id BIGINT NULL AFTER related_dispute_id,
    ADD COLUMN category VARCHAR(40) NULL AFTER related_exchange_id,
    ADD CONSTRAINT fk_support_tickets_exchange FOREIGN KEY (related_exchange_id) REFERENCES exchange_requests (id),
    ADD INDEX idx_support_tickets_exchange (related_exchange_id, status);

ALTER TABLE payments
    -- Chuỗi VietQR do payOS trả về, để vẽ mã QR ngay trong trang giao dịch
    ADD COLUMN qr_code VARCHAR(1000) NULL AFTER checkout_url,
    -- Admin đã chuyển khoản thủ công: mã giao dịch ngân hàng, ai chuyển, lúc nào, chuyển vào tài khoản nào
    ADD COLUMN payout_reference VARCHAR(100) NULL AFTER note,
    ADD COLUMN payout_account VARCHAR(255) NULL AFTER payout_reference,
    ADD COLUMN payout_by BIGINT NULL AFTER payout_account,
    ADD COLUMN payout_at TIMESTAMP NULL AFTER payout_by,
    ADD CONSTRAINT fk_payments_payout_by FOREIGN KEY (payout_by) REFERENCES users (id);

-- Tài khoản ngân hàng nhận tiền (hoàn tiền cho người mua, chi tiền cho người bán)
CREATE TABLE payout_accounts (
    user_id        BIGINT       NOT NULL PRIMARY KEY,
    bank_name      VARCHAR(100) NOT NULL,
    account_number VARCHAR(30)  NOT NULL,
    -- Phải trùng họ tên tài khoản CampusFlow (không dấu, chữ hoa) để tránh chuyển nhầm người
    account_holder VARCHAR(100) NOT NULL,
    updated_at     TIMESTAMP    NOT NULL,
    CONSTRAINT fk_payout_accounts_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

ALTER TABLE notifications
    MODIFY type ENUM('EXCHANGE_REQUESTED', 'EXCHANGE_ACCEPTED', 'EXCHANGE_REJECTED', 'EXCHANGE_CANCELLED',
                     'EXCHANGE_COMPLETED', 'REVIEW_RECEIVED', 'REPORT_RESOLVED', 'ITEM_REMOVED',
                     'WANTED_MATCH', 'REVIEW_REPLIED', 'REVIEW_HIDDEN', 'SUPPORT_REPLY',
                     'ITEM_COMMENTED', 'COMMENT_REPLIED', 'ITEM_EXPIRED', 'PRICE_COUNTER_OFFER',
                     'MEETUP_PROPOSED', 'MEETUP_CONFIRMED', 'MEETUP_REMINDER', 'FOLLOWED_SELLER_LISTED',
                     'DISPUTE_OPENED', 'DISPUTE_RESPONDED', 'DISPUTE_RESOLVED',
                     'URGENT_RESPONSE', 'URGENT_HELPER_CHOSEN',
                     'EXCHANGE_DELIVERED', 'EXCHANGE_NOT_RECEIVED',
                     'PAYMENT_RECEIVED', 'PAYMENT_REFUND_PENDING', 'PAYOUT_SENT', 'EXCHANGE_SHIPPED') NOT NULL;
