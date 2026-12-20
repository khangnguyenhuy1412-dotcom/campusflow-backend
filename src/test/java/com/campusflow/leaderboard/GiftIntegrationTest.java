package com.campusflow.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GiftIntegrationTest extends IntegrationTest {

    @Autowired
    private LeaderboardService boards;

    @Autowired
    private RewardService rewards;

    /** A finished, receiver-confirmed giveaway from {@code student} to {@code partner}, old enough for its points to count. */
    private void gaveAway(TestUser student, TestUser partner) {
        jdbcTemplate.update("INSERT INTO items(user_id,category_id,title,description,item_type,status) VALUES (?,2,'Áo','Áo','GIVEAWAY','COMPLETED')",
                student.id());
        // Not LAST_INSERT_ID(): outside a transaction each statement may use another pooled connection
        long item = jdbcTemplate.queryForObject("SELECT MAX(id) FROM items WHERE user_id = ?", Long.class, student.id());
        jdbcTemplate.update("""
                INSERT INTO exchange_requests(item_id,requester_id,status,receiver_confirmed,completed_at)
                VALUES (?,?,'COMPLETED',1,?)
                """, item, partner.id(), Timestamp.from(Instant.now().minus(Duration.ofDays(5))));
    }

    private long createGift(TestUser admin, int cost, Integer stock, int minPartners) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", "Voucher nhà sách 50.000đ", "description", "Gửi mã qua tin nhắn",
                "cost", cost, "perUserLimit", 1, "minPartners", minPartners));
        body.put("stock", stock);
        return read(mockMvc.perform(as(admin, withJson(post("/api/admin/gifts"), body))).andExpect(status().isOk()))
                .path("id").asLong();
    }

    private org.springframework.test.web.servlet.ResultActions redeem(TestUser student, long giftId, int price, UUID key) throws Exception {
        return mockMvc.perform(as(student, withJson(post("/api/users/me/gifts/redeem"),
                Map.of("giftId", giftId, "price", price, "key", key.toString(), "note", "Chiều thứ 6 ở thư viện"))));
    }

    private void decide(TestUser admin, long id, String status, String note) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("status", status);
        body.put("note", note);
        mockMvc.perform(as(admin, withJson(post("/api/admin/gifts/redemptions/{id}", id), body))).andExpect(status().isNoContent());
    }

    private String state(long id) {
        return jdbcTemplate.queryForObject("SELECT status FROM reward_redemptions WHERE id = ?", String.class, id);
    }

    @Test
    void aStudentRedeemsAGiftAndAnAdminContactsThemThenRejectsAndThePointsComeBack() throws Exception {
        TestUser student = registerVerifiedUser("Giver");
        for (int n = 0; n < 3; n++) {
            gaveAway(student, registerVerifiedUser("Partner" + n));
        }
        boards.refresh();
        long earned = rewards.wallet(student.id()).earned();
        // Three giveaways to three different people: small points each (5 + 2 for a gift)
        assertThat(earned).isEqualTo(21);
        int cost = (int) earned;

        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        mockMvc.perform(as(student, get("/api/admin/gifts"))).andExpect(status().isForbidden());
        long strict = createGift(admin, cost, null, 4);
        long gift = createGift(admin, cost, 1, 3);

        // Not enough distinct partners, a stale price, then a real redemption that is safe to repeat
        redeem(student, strict, cost, UUID.randomUUID()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("4 người")));
        redeem(student, gift, cost - 1, UUID.randomUUID()).andExpect(status().isConflict());
        UUID key = UUID.randomUUID();
        long id = read(redeem(student, gift, cost, key).andExpect(status().isOk())).path("id").asLong();
        assertThat(read(redeem(student, gift, cost, key).andExpect(status().isOk())).path("id").asLong()).isEqualTo(id);
        assertThat(rewards.wallet(student.id()).spent()).isEqualTo(cost);
        assertThat(jdbcTemplate.queryForObject("SELECT stock FROM reward_gifts WHERE id = ?", Integer.class, gift)).isZero();
        redeem(student, gift, cost, UUID.randomUUID()).andExpect(status().isConflict());
        mockMvc.perform(as(admin, get("/api/admin/gifts"))).andExpect(jsonPath("$.waiting").value(1));

        // Taking it up opens a support ticket to the student; they can no longer cancel
        decide(admin, id, "PROCESSING", null);
        assertThat(state(id)).isEqualTo("PROCESSING");
        Long ticket = jdbcTemplate.queryForObject("SELECT ticket_id FROM reward_redemptions WHERE id = ?", Long.class, id);
        assertThat(jdbcTemplate.queryForObject("SELECT user_id FROM support_tickets WHERE id = ?", Long.class, ticket)).isEqualTo(student.id());
        mockMvc.perform(as(student, post("/api/users/me/gifts/redemptions/{id}/cancel", id))).andExpect(status().isConflict());

        // Rejecting needs a reason, then gives the points and the stock back and tells the student
        mockMvc.perform(as(admin, withJson(post("/api/admin/gifts/redemptions/{id}", id), Map.of("status", "REJECTED"))))
                .andExpect(status().isBadRequest());
        decide(admin, id, "REJECTED", "Tài khoản đang bị xem xét");
        assertThat(rewards.wallet(student.id()).spent()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT stock FROM reward_gifts WHERE id = ?", Integer.class, gift)).isOne();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND type = 'GIFT_REDEMPTION_UPDATED'",
                Integer.class, student.id())).isEqualTo(2);
        mockMvc.perform(as(student, get("/api/users/me/gifts")))
                .andExpect(jsonPath("$.partners").value(3))
                .andExpect(jsonPath("$.redemptions[0].status").value("REJECTED"));
    }

    @Test
    void aStudentCancelsWhileWaitingAndADeliveredGiftKeepsItsPoints() throws Exception {
        TestUser student = registerVerifiedUser("Giver");
        for (int n = 0; n < 2; n++) {
            gaveAway(student, registerVerifiedUser("Partner" + n));
        }
        boards.refresh();
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        long gift = createGift(admin, 10, null, 2);

        long first = read(redeem(student, gift, 10, UUID.randomUUID()).andExpect(status().isOk())).path("id").asLong();
        mockMvc.perform(as(student, post("/api/users/me/gifts/redemptions/{id}/cancel", first))).andExpect(status().isNoContent());
        assertThat(state(first)).isEqualTo("CANCELLED");
        assertThat(rewards.wallet(student.id()).spent()).isZero();

        long second = read(redeem(student, gift, 10, UUID.randomUUID()).andExpect(status().isOk())).path("id").asLong();
        decide(admin, second, "PROCESSING", null);
        decide(admin, second, "DELIVERED", "Đã gửi mã voucher");
        assertThat(state(second)).isEqualTo("DELIVERED");
        assertThat(rewards.wallet(student.id()).spent()).isEqualTo(10);
        // Delivered is final
        mockMvc.perform(as(admin, withJson(post("/api/admin/gifts/redemptions/{id}", second), Map.of("status", "REJECTED", "note", "x"))))
                .andExpect(status().isConflict());
    }
}
