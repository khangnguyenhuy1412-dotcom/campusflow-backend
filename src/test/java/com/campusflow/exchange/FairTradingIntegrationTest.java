package com.campusflow.exchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Protection against people who order or list things only to spoil deals. */
class FairTradingIntegrationTest extends IntegrationTest {

    private long listing(TestUser seller, String title) throws Exception {
        return read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2, "title", title,
                "description", "Còn tốt", "itemType", "SALE", "price", 50000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private long request(TestUser buyer, long itemId) throws Exception {
        return read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void newAccountsCanOnlyKeepTwoRequestsWaiting() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        request(buyer, listing(seller, "Sách giải tích 1"));
        long second = request(buyer, listing(seller, "Sách giải tích 2"));
        long third = listing(seller, "Sách giải tích 3");
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", third))))
                .andExpect(status().isConflict());
        // Withdrawing one frees a place
        mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/cancel", second))).andExpect(status().isOk());
        request(buyer, third);
    }

    @Test
    void cancellingAgreedDealsThreeTimesBlocksTradingUntilStaffPardon() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        for (int i = 1; i <= 3; i++) {
            long id = request(buyer, listing(seller, "Bút máy số " + i));
            mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", id))).andExpect(status().isOk());
            mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/cancel", id))).andExpect(status().isOk());
        }
        // The seller is not punished for the buyer's cancellations
        assertThat(jdbcTemplate.queryForObject("select count(*) from deal_strikes where user_id = ?", Integer.class,
                seller.id())).isZero();
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", listing(seller, "Bút chì")))))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(buyer, get("/api/users/me/trust")))
                .andExpect(jsonPath("$.recentStrikes").value(3))
                .andExpect(jsonPath("$.tradingBlockedUntil").isNotEmpty());

        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        long strikeId = read(mockMvc.perform(as(moderator, get("/api/moderation/users/{id}/strikes", buyer.id())))
                .andExpect(status().isOk())).get(0).path("id").asLong();
        mockMvc.perform(as(moderator, post("/api/moderation/strikes/{id}/pardon", strikeId))).andExpect(status().isOk());
        request(buyer, listing(seller, "Thước kẻ"));
    }

    @Test
    void cancellingAfterReportingAProblemIsNotHeldAgainstYou() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long id = request(buyer, listing(seller, "Máy tính bỏ túi"));
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", id))).andExpect(status().isOk());
        // The seller acts in bad faith; the buyer reports it with an explanation, then cancels
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests/{id}/problems", id),
                Map.of("reason", "BAD_FAITH", "message", "Người bán chốt rồi không trả lời tin nhắn 5 ngày"))))
                .andExpect(status().isCreated());
        mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/cancel", id))).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("select count(*) from deal_strikes where user_id = ?", Integer.class,
                buyer.id())).isZero();

        // Staff look at the report and hold it against the seller
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        mockMvc.perform(as(admin, withJson(post("/api/moderation/exchanges/{id}/decision", id),
                        Map.of("outcome", "REFUND_BUYER", "reason", "Người bán chốt rồi bỏ, có ảnh tin nhắn",
                                "sellerSanction", "STRIKE", "closeTickets", true))))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("select count(*) from deal_strikes where user_id = ? and kind = 'STAFF_CONFIRMED'",
                Integer.class, seller.id())).isEqualTo(1);
        // The other side's record is visible in the deal
        mockMvc.perform(as(buyer, get("/api/exchange-requests/{id}/counterpart-trust", id)))
                .andExpect(jsonPath("$.recentStrikes").value(1));
    }
}
