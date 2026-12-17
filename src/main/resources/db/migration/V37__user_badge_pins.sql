CREATE TABLE user_badge_pins (
    user_id BIGINT NOT NULL,
    slot TINYINT NOT NULL,
    badge_code VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, slot),
    UNIQUE (user_id, badge_code),
    CONSTRAINT chk_badge_slot CHECK (slot BETWEEN 1 AND 3),
    CONSTRAINT fk_badge_pin_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
