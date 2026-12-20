package com.campusflow.leaderboard;

import com.campusflow.common.exception.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LeaderboardService {
    private final JdbcTemplate jdbc;
    private final LeaderboardLedger ledger;

    public enum Board { ACTIVE, COMMUNITY, TRADING }
    public enum Period { WEEK, MONTH }
    public enum Title { WEEKLY_STAR, TOP_TEN, COMMUNITY_AMBASSADOR, TOP_TRADER, THREE_WEEKS }

    public record Entry(int rank, int change, boolean newcomer, long userId, String fullName, String avatarUrl,
                        String university, long score, Long recipients, String frame) {}
    public record Result(Instant start, Instant end, Instant refreshedAt, int total, List<Entry> entries, Entry me) {}
    public record Award(Title code, LocalDate weekStart) {}

    record Standing(long id, String name, String avatar, String university, long score, long recipients,
                            Instant reached) {}

    private static Timestamp midnight(LocalDate date) {
        return Timestamp.from(date.atStartOfDay(RankingRules.ZONE).toInstant());
    }

    List<Standing> standings(Board board, LocalDate start, LocalDate end, Long universityId) {
        String metric = switch (board) {
            case ACTIVE -> "SUM(p.points)";
            case COMMUNITY -> "SUM(p.gift)";
            case TRADING -> "SUM(p.settled)";
        };
        String qualifying = switch (board) {
            case ACTIVE -> "";
            case COMMUNITY -> " AND p.gift=1";
            case TRADING -> " AND p.settled=1";
        };
        String sql = """
                SELECT u.id, u.full_name, u.avatar_url, COALESCE(s.short_name,u.university),
                       %s AS score, COUNT(DISTINCT CASE WHEN p.gift=1 THEN p.partner_id END), MAX(p.completed_at)
                FROM leaderboard_points p
                JOIN users u ON u.id=p.user_id
                LEFT JOIN universities s ON s.id=u.university_id
                WHERE p.current_flag=1 AND p.points>0 AND p.completed_at>=? AND p.completed_at<?
                  AND u.is_active=1 AND u.is_verified=1 AND (? IS NULL OR u.university_id=?) %s
                GROUP BY u.id, u.full_name, u.avatar_url, s.short_name, u.university
                """.formatted(metric, qualifying);
        List<Standing> rows = jdbc.query(sql, (rs, i) -> new Standing(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getLong(5), rs.getLong(6), rs.getTimestamp(7).toInstant()),
                midnight(start), midnight(end), universityId, universityId);
        Comparator<Standing> order = Comparator.comparingLong(Standing::score).reversed();
        if (board == Board.COMMUNITY) {
            order = order.thenComparing(Comparator.comparingLong(Standing::recipients).reversed());
        }
        rows.sort(order.thenComparing(Standing::reached).thenComparingLong(Standing::id));
        return rows;
    }

    @Transactional(readOnly = true)
    public Result board(Board board, Period period, Long universityId, int limit, Long viewer) {
        if ((limit != 10 && limit != 50) || (universityId != null && universityId < 1)) {
            throw ApiException.badRequest("Bộ lọc bảng xếp hạng không hợp lệ.");
        }
        LocalDate today = LocalDate.now(RankingRules.ZONE);
        boolean weekly = period == Period.WEEK;
        LocalDate start = weekly ? RankingRules.monday(today) : today.withDayOfMonth(1);
        LocalDate end = weekly ? start.plusWeeks(1) : start.plusMonths(1);
        LocalDate previous = weekly ? start.minusWeeks(1) : start.minusMonths(1);
        Timestamp refreshed = jdbc.queryForObject("SELECT refreshed_at FROM leaderboard_sync WHERE id=1", Timestamp.class);
        List<Standing> current = standings(board, start, end, universityId);
        Map<Long, Integer> prior = new HashMap<>();
        if (!current.isEmpty()) {
            for (Standing row : standings(board, previous, start, universityId)) {
                prior.put(row.id(), prior.size() + 1);
            }
        }
        List<Long> visibleIds = new ArrayList<>();
        for (int i = 0; i < current.size(); i++) {
            Standing row = current.get(i);
            if (i < limit || (viewer != null && viewer == row.id())) visibleIds.add(row.id());
        }
        Map<Long, String> frames = activeFrames(visibleIds);
        List<Entry> entries = new ArrayList<>();
        Entry me = null;
        for (int i = 0; i < current.size(); i++) {
            Standing row = current.get(i);
            boolean own = viewer != null && viewer == row.id();
            if (i >= limit && !own) continue;
            int rank = i + 1;
            Entry entry = new Entry(rank, prior.getOrDefault(row.id(), rank) - rank, !prior.containsKey(row.id()),
                    row.id(), row.name(), row.avatar(), row.university(), row.score(),
                    board == Board.COMMUNITY ? row.recipients() : null, frames.get(row.id()));
            if (own) me = entry;
            if (rank <= limit) entries.add(entry);
        }
        return new Result(midnight(start).toInstant(), midnight(end).toInstant(),
                refreshed == null ? null : refreshed.toInstant(), current.size(), entries, me);
    }

    private Map<Long, String> activeFrames(List<Long> userIds) {
        if (userIds.isEmpty()) return Map.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(userIds.size(), "?"));
        Map<Long, String> frames = new HashMap<>();
        jdbc.query("""
                SELECT g.user_id, g.code
                FROM reward_grants g JOIN reward_catalog c ON c.code = g.code
                WHERE g.equipped = 1 AND g.state = 'OWNED' AND g.expires_at > CURRENT_TIMESTAMP
                  AND c.kind = 'FRAME' AND g.user_id IN (""" + placeholders + ")",
                rs -> { frames.put(rs.getLong(1), rs.getString(2)); },
                userIds.toArray());
        return frames;
    }

    @Scheduled(fixedDelayString = "PT5M")
    @Transactional
    public void refresh() {
        Instant now = Instant.now();
        ledger.reconcile(now);
        LocalDate week = RankingRules.monday(now.atZone(RankingRules.ZONE).toLocalDate()).minusWeeks(1);
        List<Standing> active = standings(Board.ACTIVE, week, week.plusWeeks(1), null);
        Set<Long> streak = new HashSet<>();
        jdbc.update("DELETE FROM leaderboard_titles");
        for (Standing row : active.stream().limit(10).toList()) {
            award(row.id(), Title.TOP_TEN, week);
            streak.add(row.id());
        }
        if (!active.isEmpty()) award(active.getFirst().id(), Title.WEEKLY_STAR, week);
        for (int i = 1; i <= 2 && !streak.isEmpty(); i++) {
            LocalDate earlier = week.minusWeeks(i);
            streak.retainAll(standings(Board.ACTIVE, earlier, earlier.plusWeeks(1), null).stream()
                    .limit(10).map(Standing::id).toList());
        }
        for (long userId : streak) award(userId, Title.THREE_WEEKS, week);
        standings(Board.COMMUNITY, week, week.plusWeeks(1), null).stream().findFirst()
                .ifPresent(row -> award(row.id(), Title.COMMUNITY_AMBASSADOR, week));
        standings(Board.TRADING, week, week.plusWeeks(1), null).stream().findFirst()
                .ifPresent(row -> award(row.id(), Title.TOP_TRADER, week));
    }

    private void award(long userId, Title title, LocalDate week) {
        jdbc.update("INSERT INTO leaderboard_titles (user_id,title_code,week_start) VALUES (?,?,?)",
                userId, title.name(), week);
    }

    @Transactional(readOnly = true)
    public List<Award> titles(Long userId) {
        return jdbc.query("""
                SELECT t.title_code, t.week_start FROM leaderboard_titles t JOIN users u ON t.user_id=u.id
                WHERE t.user_id=? AND u.is_active=1 AND t.week_start=? ORDER BY t.title_code
                """, (rs, i) -> new Award(Title.valueOf(rs.getString(1)), rs.getDate(2).toLocalDate()),
                userId, RankingRules.monday(LocalDate.now(RankingRules.ZONE)).minusWeeks(1));
    }
}
