-- Only this projection is written by the ranking job. No triggers on trading tables.
CREATE TABLE leaderboard_sync (
    id TINYINT PRIMARY KEY,
    refreshed_at TIMESTAMP(6) NULL
);
INSERT INTO leaderboard_sync (id) VALUES (1);

-- Older revisions keep NULL in current_flag. MySQL allows multiple NULLs in a unique key.
CREATE TABLE leaderboard_points (
    revision BIGINT PRIMARY KEY AUTO_INCREMENT,
    exchange_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    partner_id BIGINT NOT NULL,
    completed_at TIMESTAMP NOT NULL,
    points SMALLINT NOT NULL,
    gift BOOLEAN NOT NULL,
    textbook BOOLEAN NOT NULL,
    settled BOOLEAN NOT NULL,
    five_stars BOOLEAN NOT NULL,
    new_partner BOOLEAN NOT NULL,
    recorded_at TIMESTAMP(6) NOT NULL,
    current_flag TINYINT NULL DEFAULT 1,
    UNIQUE KEY uq_leaderboard_event (exchange_id, user_id, current_flag),
    INDEX ix_leaderboard_period (current_flag, completed_at, user_id),
    INDEX ix_leaderboard_history (user_id, revision)
);

CREATE TABLE leaderboard_titles (
    user_id BIGINT NOT NULL,
    title_code VARCHAR(32) NOT NULL,
    week_start DATE NOT NULL,
    PRIMARY KEY (user_id, title_code)
);
