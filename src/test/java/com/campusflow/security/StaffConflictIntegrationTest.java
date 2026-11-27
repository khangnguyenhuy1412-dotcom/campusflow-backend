package com.campusflow.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Admin accounts only manage the platform, and nobody on the staff decides a case about themselves.
 */
class StaffConflictIntegrationTest extends IntegrationTest {

    private static final String ADMIN_REFUSAL = "Admin accounts manage the platform and cannot buy, sell or chat with users";

    private long listItem(TestUser seller) throws Exception {
        return read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Tai nghe Sony WH-1000XM4", "description", "Còn bảo hành",
                        "itemType", "SALE", "price", 3000000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void adminCannotTradeButStillReadsAndModerates() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        long itemId = listItem(seller);
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);

        // Every marketplace write is refused with an explanation the web app can show
        mockMvc.perform(as(admin, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Sách", "description", "x", "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(ADMIN_REFUSAL));
        mockMvc.perform(as(admin, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value(ADMIN_REFUSAL));
        mockMvc.perform(as(admin, withJson(post("/api/conversations"), Map.of("itemId", itemId))))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(admin, put("/api/users/me/favorites/{id}", itemId)))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(admin, put("/api/users/{id}/follow", seller.id())))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(admin, withJson(post("/api/items/{id}/comments", itemId), Map.of("content", "Còn không bạn?"))))
                .andExpect(status().isForbidden());

        // Reading and moderating keep working
        mockMvc.perform(as(admin, get("/api/items/{id}", itemId))).andExpect(status().isOk());
        mockMvc.perform(as(admin, get("/api/users/me"))).andExpect(status().isOk());
        mockMvc.perform(as(admin, get("/api/admin/stats"))).andExpect(status().isOk());

        // An ordinary student is not affected
        TestUser buyer = registerVerifiedUser("Buyer");
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated());
    }

    @Test
    void moderatorCannotDecideAReportAboutThemselves() throws Exception {
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        long itemId = listItem(moderator);
        TestUser reporter = registerVerifiedUser("Reporter");
        long reportId = read(mockMvc.perform(as(reporter, withJson(post("/api/reports"), Map.of(
                        "targetType", "ITEM", "targetId", itemId, "reason", "SCAM", "details", "Đòi chuyển khoản trước")))))
                .path("id").asLong();

        mockMvc.perform(as(moderator, withJson(post("/api/moderation/reports/{id}/dismiss", reportId), Map.of("note", "Không sao"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("You cannot decide a report that involves you"));
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/reports/{id}/resolve", reportId), Map.of("action", "NONE"))))
                .andExpect(status().isForbidden());

        // Another staff member can
        TestUser other = withRole(registerVerifiedUser("Mod2"), Role.MODERATOR);
        mockMvc.perform(as(other, withJson(post("/api/moderation/reports/{id}/resolve", reportId), Map.of("action", "NONE"))))
                .andExpect(status().isOk());
    }

    @Test
    void moderatorCannotDecideAComplaintAboutTheirOwnDeal() throws Exception {
        TestUser moderator = withRole(registerVerifiedUser("ModSeller"), Role.MODERATOR);
        long itemId = listItem(moderator);
        TestUser buyer = registerVerifiedUser("Buyer");
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        mockMvc.perform(as(moderator, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(moderator, post("/api/exchange-requests/{id}/complete", requestId))).andExpect(status().isOk());
        long disputeId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests/{id}/dispute", requestId),
                        Map.of("reason", "COUNTERFEIT", "description", "Tai nghe là hàng nhái, không kết nối được"))))
                .andExpect(status().isCreated())).path("id").asLong();

        mockMvc.perform(as(moderator, withJson(post("/api/moderation/disputes/{id}/resolve", disputeId), Map.of("buyerWins", false))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("You cannot decide a complaint about your own deal"));

        TestUser other = withRole(registerVerifiedUser("Mod2"), Role.MODERATOR);
        mockMvc.perform(as(other, withJson(post("/api/moderation/disputes/{id}/resolve", disputeId), Map.of("buyerWins", true))))
                .andExpect(status().isOk());
    }
}
