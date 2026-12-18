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
                    INSERT INTO exchange_requests(item_id,requester_id,status,handover_verified,completed_at)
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
        assertThat(w.earned()).isEqualTo(135);
        assertThat(w.grants()).hasSize(7);
        long frame=w.grants().stream().filter(g->g.code().equals("GOLD")).findFirst().orElseThrow().id();
        rewards.use(user,frame,"CLAIM",null);
        rewards.use(user,frame,"EQUIP",null);
        assertThat(rewards.profile(user)).containsExactly("GOLD");
        UUID key=UUID.randomUUID();
        rewards.redeem(user,"OCEAN",50,key);
        rewards.redeem(user,"OCEAN",50,key);
        assertThat(rewards.wallet(user).spent()).isEqualTo(50);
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
}
