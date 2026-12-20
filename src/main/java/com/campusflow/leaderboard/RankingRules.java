package com.campusflow.leaderboard;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RankingRules {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final int PAIR_LIMIT = 3;

    static LocalDate monday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    record Deal(long id, long owner, long requester, Instant completed, boolean gift, boolean textbook,
                boolean settled, boolean ownerStars, boolean requesterStars) {}

    record Key(long exchange, long user) {}

    record Score(Key key, long partner, Instant completed, int points, boolean gift, boolean textbook,
                 boolean settled, boolean stars, boolean newPartner) {
        Score revoked() {
            return new Score(key, partner, completed, 0, false, false, false, false, false);
        }
    }

    private record Pair(long low, long high) {}

    // Input is ordered by completion time then exchange ID. Direction never resets the pair cap.
    static List<Score> score(List<Deal> ordered) {
        Set<Pair> ever = new HashSet<>();
        Map<Pair, Integer> weekly = new HashMap<>();
        LocalDate week = null;
        List<Score> result = new ArrayList<>();
        for (Deal deal : ordered) {
            LocalDate start = monday(deal.completed.atZone(ZONE).toLocalDate());
            if (!start.equals(week)) {
                weekly.clear();
                week = start;
            }
            Pair pair = new Pair(Math.min(deal.owner, deal.requester), Math.max(deal.owner, deal.requester));
            if (pair.low == pair.high || weekly.merge(pair, 1, Integer::sum) > PAIR_LIMIT) continue;
            boolean first = ever.add(pair);
            result.add(forParticipant(deal, true, first));
            result.add(forParticipant(deal, false, first));
        }
        return result;
    }

    private static Score forParticipant(Deal deal, boolean owner, boolean first) {
        boolean gift = owner && deal.gift;
        boolean book = gift && deal.textbook;
        boolean stars = owner ? deal.ownerStars : deal.requesterStars;
        // A giveaway costs nothing to fake, so it adds little; a deal paid through CampusFlow moved real money
        int points = 10 + (gift ? 5 : 0) + (book ? 2 : 0) + (deal.settled ? 20 : 0)
                + (stars ? 5 : 0) + (first ? 3 : 0);
        return new Score(new Key(deal.id, owner ? deal.owner : deal.requester),
                owner ? deal.requester : deal.owner, deal.completed, points, gift, book, deal.settled, stars, first);
    }
}
