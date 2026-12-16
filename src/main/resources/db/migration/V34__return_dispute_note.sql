-- The seller's explanation when a returned item came back wrong; staff read it in the returns queue.
ALTER TABLE exchange_requests
    ADD COLUMN return_dispute_note VARCHAR(500) NULL AFTER return_disputed_at,
    ADD INDEX idx_exchange_requests_return_disputed (return_disputed_at);
