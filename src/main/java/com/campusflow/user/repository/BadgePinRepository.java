package com.campusflow.user.repository;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class BadgePinRepository {

    private final JdbcTemplate jdbc;

    public List<String> findCodes(Long userId) {
        return jdbc.queryForList("SELECT badge_code FROM user_badge_pins WHERE user_id = ? ORDER BY slot",
                String.class, userId);
    }

    public void replace(Long userId, List<String> codes) {
        // Serialize two edits even when this user has no pins yet.
        jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, userId);
        jdbc.update("DELETE FROM user_badge_pins WHERE user_id = ?", userId);
        for (int i = 0; i < codes.size(); i++) {
            jdbc.update("INSERT INTO user_badge_pins (user_id, slot, badge_code) VALUES (?, ?, ?)",
                    userId, i + 1, codes.get(i));
        }
    }
}
