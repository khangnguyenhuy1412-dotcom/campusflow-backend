package com.campusflow.leaderboard;

import com.campusflow.leaderboard.RankingRules.Deal;
import com.campusflow.leaderboard.RankingRules.Key;
import com.campusflow.leaderboard.RankingRules.Score;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LeaderboardLedger {
    private final JdbcTemplate jdbc;

    // EXISTS keeps repeated payment attempts and reviews from multiplying a handover.
    private List<Deal> eligible(Instant now) {
        return jdbc.query("""
                SELECT e.id, i.user_id, e.requester_id, e.completed_at, i.item_type = 'GIVEAWAY',
                       c.slug = 'giao-trinh-sach',
                       EXISTS (SELECT 1 FROM payments p WHERE p.exchange_request_id=e.id AND p.status='SETTLED'),
                       EXISTS (SELECT 1 FROM reviews r WHERE r.exchange_request_id=e.id AND r.reviewee_id=i.user_id
                               AND r.reviewer_id=e.requester_id AND r.rating=5 AND r.hidden=0),
                       EXISTS (SELECT 1 FROM reviews r WHERE r.exchange_request_id=e.id AND r.reviewee_id=e.requester_id
                               AND r.reviewer_id=i.user_id AND r.rating=5 AND r.hidden=0)
                FROM exchange_requests e
                JOIN items i ON i.id=e.item_id
                JOIN categories c ON c.id=i.category_id
                JOIN users a ON a.id=i.user_id
                JOIN users b ON b.id=e.requester_id
                WHERE e.receiver_confirmed=1 AND e.status='COMPLETED' AND e.completed_at <= ?
                  AND a.is_active=1 AND b.is_active=1 AND a.is_verified=1 AND b.is_verified=1
                  AND NOT EXISTS (SELECT 1 FROM payments p WHERE p.exchange_request_id=e.id AND p.status='REFUNDED')
                  AND NOT EXISTS (SELECT 1 FROM disputes d WHERE d.exchange_request_id=e.id
                                  AND d.status IN ('OPEN','RESOLVED_FOR_BUYER'))
                  AND NOT EXISTS (SELECT 1 FROM reports r WHERE r.target_type='ITEM'
                                  AND r.target_item_id IN (i.id, e.offered_item_id)
                                  AND r.reason IN ('SCAM','COUNTERFEIT') AND r.status='RESOLVED'
                                  AND r.action IN ('REMOVE_ITEM','BAN_USER'))
                ORDER BY e.completed_at, e.id
                """, (rs, row) -> new Deal(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getTimestamp(4).toInstant(),
                rs.getBoolean(5), rs.getBoolean(6), rs.getBoolean(7), rs.getBoolean(8), rs.getBoolean(9)), Timestamp.from(now));
    }

    void reconcile(Instant now) {
        // Serialize refreshes across application instances without locking any trading rows.
        jdbc.queryForObject("SELECT id FROM leaderboard_sync WHERE id=1 FOR UPDATE", Integer.class);
        Map<Key, Score> prior = new HashMap<>();
        jdbc.query("SELECT * FROM leaderboard_points WHERE current_flag=1", rs -> {
            Key key = new Key(rs.getLong("exchange_id"), rs.getLong("user_id"));
            prior.put(key, new Score(key, rs.getLong("partner_id"), rs.getTimestamp("completed_at").toInstant(),
                    rs.getInt("points"), rs.getBoolean("gift"), rs.getBoolean("textbook"), rs.getBoolean("settled"),
                    rs.getBoolean("five_stars"), rs.getBoolean("new_partner")));
        });
        List<Score> changes = new java.util.ArrayList<>();
        for (Score score : RankingRules.score(eligible(now))) {
            if (!score.equals(prior.remove(score.key()))) changes.add(score);
        }
        for (Score removed : prior.values()) {
            if (removed.points() > 0) changes.add(removed.revoked());
        }
        if (!changes.isEmpty()) {
            jdbc.batchUpdate("""
                    UPDATE leaderboard_points SET current_flag=NULL
                    WHERE exchange_id=? AND user_id=? AND current_flag=1
                    """, changes, 250, (ps, score) -> {
                ps.setLong(1, score.key().exchange());
                ps.setLong(2, score.key().user());
            });
            jdbc.batchUpdate("""
                    INSERT INTO leaderboard_points (exchange_id, user_id, partner_id, completed_at, points,
                        gift, textbook, settled, five_stars, new_partner, recorded_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, changes, 250, (ps, score) -> {
                ps.setLong(1, score.key().exchange());
                ps.setLong(2, score.key().user());
                ps.setLong(3, score.partner());
                ps.setTimestamp(4, Timestamp.from(score.completed()));
                ps.setInt(5, score.points());
                ps.setBoolean(6, score.gift());
                ps.setBoolean(7, score.textbook());
                ps.setBoolean(8, score.settled());
                ps.setBoolean(9, score.stars());
                ps.setBoolean(10, score.newPartner());
                ps.setTimestamp(11, Timestamp.from(now));
            });
        }
        jdbc.update("UPDATE leaderboard_sync SET refreshed_at=? WHERE id=1", Timestamp.from(now));
    }
}
