package com.campusflow.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.leaderboard.LeaderboardService.Award;
import com.campusflow.leaderboard.LeaderboardService.Board;
import com.campusflow.leaderboard.LeaderboardService.Period;
import com.campusflow.leaderboard.LeaderboardService.Title;
import com.campusflow.support.IntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

class LeaderboardIntegrationTest extends IntegrationTest {
    @Autowired
    private LeaderboardService service;

    private long student() {
        String email = UUID.randomUUID() + "@example.test";
        jdbcTemplate.update("INSERT INTO users(email,password,full_name,is_verified) VALUES (?,'test','Test student',1)", email);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email=?", Long.class, email);
    }

    private long deal(long owner, long partner, boolean gift, Instant time) {
        jdbcTemplate.update("""
                INSERT INTO items(user_id,category_id,title,description,item_type,status)
                VALUES (?,1,'Test book','Fixture',?,'COMPLETED')
                """, owner, gift ? "GIVEAWAY" : "SALE");
        Long item = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbcTemplate.update("""
                INSERT INTO exchange_requests(item_id,requester_id,status,receiver_confirmed,completed_at)
                VALUES (?,?,'COMPLETED',1,?)
                """, item, partner, Timestamp.from(time));
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void payment(long id, long seller, long buyer) {
        jdbcTemplate.update("""
                INSERT INTO payments(exchange_request_id,payer_id,payee_id,amount,provider,status,txn_ref,expires_at)
                VALUES (?,?,?,10000,'MOCK','SETTLED',?,CURRENT_TIMESTAMP)
                """, id, buyer, seller, UUID.randomUUID().toString());
    }

    @Test
    @Transactional
    void keepsAuditableRevisionsAndOnlyCountsVerifiedEligibleTransactions() throws Exception {
        long a = student(), b = student();
        long id = deal(a, b, false, Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        long unverified = deal(a, b, true, Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        jdbcTemplate.update("UPDATE exchange_requests SET receiver_confirmed=0 WHERE id=?", unverified);
        payment(id, a, b);
        jdbcTemplate.update("INSERT INTO reviews(exchange_request_id,reviewer_id,reviewee_id,rating) VALUES (?,?,?,5)", id,b,a);
        service.refresh();
        service.refresh();
        assertThat(jdbcTemplate.queryForList("SELECT points FROM leaderboard_points WHERE exchange_id=? ORDER BY user_id", Integer.class, id))
                .containsExactly(38, 33);
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me().score()).isEqualTo(38);
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me().frame()).isNull();
        jdbcTemplate.update("""
                INSERT INTO reward_grants(user_id,code,origin,source_key,cost,duration_days,state,equipped,expires_at)
                VALUES (?,'GOLD','Test','lb-frame-test',0,7,'OWNED',1,CURRENT_TIMESTAMP + INTERVAL 7 DAY)
                """, a);
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me().frame()).isEqualTo("GOLD");
        jdbcTemplate.update("DELETE FROM reward_grants WHERE source_key='lb-frame-test'");
        assertThat(service.board(Board.ACTIVE, Period.MONTH, null, 50, b).me().score()).isEqualTo(33);
        assertThat(service.board(Board.TRADING, Period.WEEK, null, 10, a).me().score()).isOne();
        assertThat(service.board(Board.COMMUNITY, Period.WEEK, null, 10, a).me()).isNull();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, 999999L, 10, a).me()).isNull();
        var response = read(mockMvc.perform(get("/api/leaderboard")).andExpect(status().isOk()));
        assertThat(response.toString()).doesNotContain("email", "amount", "partnerId", "exchangeId");
        mockMvc.perform(get("/api/leaderboard?limit=51")).andExpect(status().isBadRequest());
        jdbcTemplate.update("UPDATE reviews SET hidden=1 WHERE exchange_request_id=?", id);
        service.refresh();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me().score()).isEqualTo(33);
        jdbcTemplate.update("INSERT INTO disputes(exchange_request_id,reason,description) VALUES (?,'OTHER','test')", id);
        service.refresh();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me()).isNull();
        jdbcTemplate.update("UPDATE disputes SET status='RESOLVED_FOR_SELLER' WHERE exchange_request_id=?", id);
        service.refresh();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me().score()).isEqualTo(33);
        jdbcTemplate.update("UPDATE payments SET status='REFUNDED' WHERE exchange_request_id=?", id);
        service.refresh();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, null, 10, a).me()).isNull();
        assertThat(jdbcTemplate.queryForList("""
                SELECT points FROM leaderboard_points WHERE user_id=? ORDER BY revision
                """, Integer.class, a)).containsExactly(38, 33, 0, 33, 0);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM exchange_requests WHERE id=?", String.class,id))
                .isEqualTo("COMPLETED");
    }

    @Test
    @Transactional
    void onlyConfirmedFraudExcludesAListingAndSchoolFilterKeepsEligibleMembers() {
        long a = student(), b = student();
        Long school = jdbcTemplate.queryForObject("SELECT MIN(id) FROM universities", Long.class);
        assertThat(school).isNotNull();
        jdbcTemplate.update("UPDATE users SET university_id=? WHERE id=?", school, a);
        long exchange = deal(a, b, true, Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        Long item = jdbcTemplate.queryForObject("SELECT item_id FROM exchange_requests WHERE id=?", Long.class, exchange);
        jdbcTemplate.update("""
                INSERT INTO reports(reporter_id,target_type,target_user_id,target_item_id,reason)
                VALUES (?,'ITEM',?,?,'SCAM')
                """, b, a, item);
        service.refresh();
        var filtered = service.board(Board.COMMUNITY, Period.WEEK, school, 50, a);
        assertThat(filtered.me().score()).isOne();
        assertThat(filtered.me().recipients()).isOne();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, school, 10, b).me()).isNull();
        jdbcTemplate.update("UPDATE reports SET status='RESOLVED', action='REMOVE_ITEM' WHERE target_item_id=?", item);
        service.refresh();
        assertThat(service.board(Board.ACTIVE, Period.WEEK, school, 10, a).me()).isNull();
    }

    @Test
    @Transactional
    void awardsOnlyCompletedWeeksAndReturnsPersonalRankOutsideTopTen() throws Exception {
        // Other test classes commit deals dated a few days back, which land in last week early in the week;
        // set their users aside (rolled back with this test) so only the users below compete for the titles.
        jdbcTemplate.update("UPDATE users SET is_active=0");
        long a = student(), b = student();
        LocalDate start = RankingRules.monday(LocalDate.now(RankingRules.ZONE));
        for (int week = 3; week >= 1; week--) {
            Instant at = start.minusWeeks(week).atStartOfDay(RankingRules.ZONE).toInstant();
            deal(a,b,true,at);
            payment(deal(a,b,false,at), a,b);
        }
        for (int i = 0; i < 11; i++) deal(student(),student(),true,Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        deal(a,b,false,Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        service.refresh();
        assertThat(service.titles(a)).extracting(Award::code).containsExactlyInAnyOrder(Title.WEEKLY_STAR,
                Title.TOP_TEN, Title.THREE_WEEKS, Title.COMMUNITY_AMBASSADOR, Title.TOP_TRADER);
        var result = service.board(Board.ACTIVE, Period.WEEK, null, 10, a);
        assertThat(result.entries()).hasSize(10);
        assertThat(result.me()).isNotNull();
        assertThat(result.me().rank()).isGreaterThan(10);
        assertThat(result.me().change()).isEqualTo(1-result.me().rank());
        assertThat(result.me().newcomer()).isFalse();
        var awards = read(mockMvc.perform(get("/api/leaderboard/titles?userId=" + a)).andExpect(status().isOk()));
        assertThat(awards.size()).isEqualTo(5);
    }
}
