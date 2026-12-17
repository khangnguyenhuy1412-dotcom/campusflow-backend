ALTER TABLE users
    ADD COLUMN bio VARCHAR(160) NULL,
    ADD COLUMN cover_url VARCHAR(500) NULL;

-- Keep every existing item conversation and its unique (item_id, buyer_id) index.
-- A direct conversation has the same two participant columns and no listing.
ALTER TABLE conversations
    MODIFY COLUMN item_id BIGINT NULL,
    ADD COLUMN direct_pair VARCHAR(41) NULL,
    ADD CONSTRAINT uq_conversations_direct_pair UNIQUE (direct_pair);
