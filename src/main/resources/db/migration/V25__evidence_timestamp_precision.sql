-- ==============================================================================
-- V25__evidence_timestamp_precision.sql: Lưu thời điểm đến micro giây cho bằng chứng và khiếu nại
-- TIMESTAMP thường chỉ lưu đến giây, nên một video tải lên cùng giây với lúc mở khiếu nại không thể
-- xác định là "trước" hay "sau" khiếu nại - trong khi đó chính là điều dùng để bảo vệ người bán.
-- ==============================================================================

ALTER TABLE evidence_files
    MODIFY created_at TIMESTAMP(6) NULL DEFAULT CURRENT_TIMESTAMP(6);

ALTER TABLE disputes
    MODIFY created_at TIMESTAMP(6) NULL DEFAULT CURRENT_TIMESTAMP(6);
