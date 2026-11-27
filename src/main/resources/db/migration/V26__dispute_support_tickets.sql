-- ==============================================================================
-- V26__dispute_support_tickets.sql: Gắn cuộc trò chuyện hỗ trợ với một khiếu nại giao dịch
-- Người mua / người bán nhắn riêng cho ban quản trị về khiếu nại; ban quản trị cũng chủ động hỏi
-- từng bên. Mỗi bên một cuộc trò chuyện riêng, không gộp chung để hai bên không cãi nhau trực tiếp.
-- ==============================================================================

ALTER TABLE support_tickets
    ADD COLUMN related_dispute_id BIGINT NULL AFTER related_report_id,
    ADD CONSTRAINT fk_support_tickets_dispute FOREIGN KEY (related_dispute_id) REFERENCES disputes (id) ON DELETE SET NULL,
    ADD INDEX idx_support_tickets_dispute (related_dispute_id, user_id, status);
