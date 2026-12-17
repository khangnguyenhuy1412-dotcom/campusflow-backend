package com.campusflow.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.campusflow.leaderboard.RankingRules.Deal;
import com.campusflow.leaderboard.RankingRules.Score;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class RankingRulesTest {
    @Test
    void scoresBothParticipantsButOnlyTheDonorGetsGiftAndBookPoints() {
        Instant now = Instant.now();
        var rows = RankingRules.score(List.of(
                new Deal(1, 1, 2, now, true, true, false, true, false),
                new Deal(2, 2, 1, now, false, true, true, false, true),
                new Deal(3, 1, 1, now, true, true, false, true, true)));
        assertThat(rows).extracting(Score::points).containsExactly(38, 13, 30, 35);
    }

    @Test
    void weeklyCapFollowsVietnamMondayAcrossMonthsAndBothDirections() {
        Instant sunday = Instant.parse("2026-05-31T16:59:59Z");
        var rows = RankingRules.score(List.of(deal(1, sunday), deal(2, sunday), deal(3, sunday),
                deal(4, sunday), deal(5, sunday.plusSeconds(1))));
        assertThat(rows).extracting(s -> s.key().exchange()).containsExactly(1L, 1L, 2L, 2L, 3L, 3L, 5L, 5L);
        assertThat(rows).extracting(Score::points).containsExactly(13, 13, 10, 10, 10, 10, 10, 10);
    }

    private Deal deal(long id, Instant at) {
        return new Deal(id, id % 2 + 1, 2 - id % 2, at, false, false, false, false, false);
    }
}
