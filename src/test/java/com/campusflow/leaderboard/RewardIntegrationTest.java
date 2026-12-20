package com.campusflow.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.common.exception.ApiException;
import com.campusflow.support.IntegrationTest;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

class RewardIntegrationTest extends IntegrationTest {
    @Autowired RewardService rewards;
    @Autowired RewardPeriods periods;
    @Autowired LeaderboardService boards;

    @Test
    void protectedRoutes() throws Exception {
        mockMvc.perform(get("/api/users/me/rewards")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/rewards/showcase")).andExpect(status().isOk());
        mockMvc.perform(get("/api/rewards/profile/1")).andExpect(status().isOk());
        TestUser user=registerVerifiedUser("RewardStudent");
        mockMvc.perform(as(user,get("/api/admin/rewards"))).andExpect(status().isForbidden());
        mockMvc.perform(as(user,get("/api/users/me/rewards"))).andExpect(status().isOk());
    }

    @Test
    @Transactional
    void lifecycle() {
        LocalDate week=RewardPeriods.lastWeek().minusWeeks(2);
        jdbcTemplate.update("INSERT INTO users(email,password,full_name,is_verified) VALUES ('rewards-test@test.dev','test','Reward',1)");
        long user=jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        jdbcTemplate.update("INSERT INTO users(email,password,full_name,is_verified) VALUES ('partner-test@test.dev','test','Partner',1)");
        long partner=jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        for(int i=0;i<3;i++) {
            jdbcTemplate.update("INSERT INTO items(user_id,category_id,title,description,item_type,status) VALUES (?,1,'Book','Book','GIVEAWAY','COMPLETED')",user);
            jdbcTemplate.update("""
                    INSERT INTO exchange_requests(item_id,requester_id,status,receiver_confirmed,completed_at)
                    VALUES (LAST_INSERT_ID(),?,'COMPLETED',1,?)
                    """,partner,Timestamp.from(week.atStartOfDay(RankingRules.ZONE).toInstant()));
        }
        boards.refresh();
        rewards.configure("GOLD",0,7,true,2);
        var restricted=periods.preview(week);
        assertThat(restricted.winners()).extracting(w->w.product().code()).doesNotContain("GOLD");
        rewards.configure("GOLD",0,7,true,1);
        var p=periods.preview(week);
        assertThat(p.hash()).isNotEqualTo(restricted.hash());
        assertThat(p.hold()).isNull();
        periods.approve(partner,week,p.hash());
        assertThat(periods.preview(week).approved()).isTrue();
        var w=rewards.wallet(user);
        // Three giveaway textbooks to the same person in one week: only two count, 5 + 2 + 3 points each
        assertThat(w.earned()).isEqualTo(20);
        assertThat(w.grants()).hasSize(7);
        long frame=w.grants().stream().filter(g->g.code().equals("GOLD")).findFirst().orElseThrow().id();
        rewards.use(user,frame,"CLAIM",null);
        rewards.use(user,frame,"EQUIP",null);
        assertThat(rewards.profile(user)).containsExactly("GOLD");
        rewards.configure("OCEAN",15,14,true,1);
        UUID key=UUID.randomUUID();
        rewards.redeem(user,"OCEAN",15,key);
        rewards.redeem(user,"OCEAN",15,key);
        assertThat(rewards.wallet(user).spent()).isEqualTo(15);
        rewards.use(user,rewards.wallet(user).grants().getFirst().id(),"EQUIP",null);
        assertThat(rewards.profile(user)).containsExactly("OCEAN");
        rewards.revoke(partner,frame,"test");
        jdbcTemplate.update("INSERT INTO items(user_id,category_id,title,description,item_type) VALUES (?,1,'Active','Active','GIVEAWAY')",user);
        long item=jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        long promo=w.grants().stream().filter(g->g.code().equals("BUMP")).findFirst().orElseThrow().id();
        rewards.use(user,promo,"CLAIM",null);
        rewards.use(user,promo,"USE",item);
        assertThat(rewards.showcase(null)).extracting(RewardService.Promotion::id).contains(item);
        jdbcTemplate.update("UPDATE items SET status='HIDDEN' WHERE id=?",item);
        assertThat(rewards.showcase(null)).isEmpty();
        assertThatThrownBy(()->periods.approve(partner,week,p.hash())).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->rewards.use(partner,promo,"USE",item)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->rewards.redeem(user,"PASS",120,UUID.randomUUID())).isInstanceOf(ApiException.class);
    }

    @Test
    @Transactional
    void passCannotBeUsedWhileForestIsStillActive() {
        LocalDate week=RewardPeriods.lastWeek().minusWeeks(2);
        jdbcTemplate.update("INSERT INTO users(email,password,full_name,is_verified) VALUES ('pass-test@test.dev','test','PassUser',1)");
        long user=jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        jdbcTemplate.update("INSERT INTO users(email,password,full_name,is_verified) VALUES ('pass-partner@test.dev','test','PassPartner',1)");
        long partner=jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        for(int i=0;i<3;i++) {
            jdbcTemplate.update("INSERT INTO items(user_id,category_id,title,description,item_type,status) VALUES (?,1,'Book','Book','GIVEAWAY','COMPLETED')",user);
            jdbcTemplate.update("""
                    INSERT INTO exchange_requests(item_id,requester_id,status,receiver_confirmed,completed_at)
                    VALUES (LAST_INSERT_ID(),?,'COMPLETED',1,?)
                    """,partner,Timestamp.from(week.atStartOfDay(RankingRules.ZONE).toInstant()));
        }
        boards.refresh();
        var p=periods.preview(week);
        periods.approve(partner,week,p.hash());
        // User has 20 mature CP and an active READY FOREST grant from Top 1.
        rewards.configure("PASS",20,30,true,1);
        rewards.redeem(user,"PASS",20,UUID.randomUUID());
        long passId=rewards.wallet(user).grants().stream().filter(g->g.code().equals("PASS")).findFirst().orElseThrow().id();
        long forestId=rewards.wallet(user).grants().stream().filter(g->g.code().equals("FOREST")).findFirst().orElseThrow().id();
        assertThatThrownBy(()->rewards.use(user,passId,"USE",null)).isInstanceOf(ApiException.class);
        assertThat(rewards.wallet(user).grants().stream().filter(g->g.id()==passId).findFirst().orElseThrow().state()).isEqualTo("OWNED");
        // Once the existing FOREST expires, PASS can be used cleanly.
        jdbcTemplate.update("UPDATE reward_grants SET expires_at=CURRENT_TIMESTAMP - INTERVAL 1 MINUTE WHERE id=?",forestId);
        rewards.use(user,passId,"USE",null);
        assertThat(rewards.wallet(user).grants().stream().filter(g->g.id()==passId).findFirst().orElseThrow().state()).isEqualTo("USED");
        assertThat(rewards.wallet(user).grants().stream().filter(g->g.code().equals("FOREST") && g.state().equals("OWNED")).count()).isOne();
    }
}
