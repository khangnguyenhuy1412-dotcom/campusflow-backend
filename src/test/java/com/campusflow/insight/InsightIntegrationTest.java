package com.campusflow.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.assistant.service.AssistantTools;
import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * On-page AI notes with AI off (as in every test): the raw facts still come back, nothing private leaks,
 * and the staff notes respect the same access rules as reading the material by hand.
 */
class InsightIntegrationTest extends IntegrationTest {

    @Autowired
    private AssistantTools tools;

    private long listItem(TestUser seller) throws Exception {
        return read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Máy tính Casio fx-580", "description", "Còn tốt, có hộp",
                        "itemType", "SALE", "price", 300_000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void listingSafetyAndProfileSummaryReturnFactsWithoutContactDetails() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = listItem(seller);

        JsonNode safety = read(mockMvc.perform(as(buyer, post("/api/ai/items/{id}/safety", itemId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAvailable").value(false))
                .andExpect(jsonPath("$.text").doesNotExist())
                .andExpect(jsonPath("$.facts.seller.userId").value(seller.id()))
                .andExpect(jsonPath("$.facts.priceComparison.askingPrice").value(300_000)));
        assertThat(safety.toString()).doesNotContain(seller.email());

        mockMvc.perform(as(buyer, post("/api/ai/users/{id}/summary", seller.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.reviews").isArray())
                .andExpect(jsonPath("$.facts.reviewsByKind.viaCampusflow").value(0));

        mockMvc.perform(as(buyer, withJson(post("/api/ai/review-coach"),
                        Map.of("rating", 2, "comment", "Tệ", "lowRatingReason", "RUDE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.draft").value("Tệ"));

        // Unverified accounts can only browse; AI notes cost money
        TestUser unverified = registerUser("Guest");
        mockMvc.perform(as(unverified, post("/api/ai/items/{id}/safety", itemId))).andExpect(status().isForbidden());
    }

    @Test
    void assistantOnlyReadsTheStudentsOwnDeals() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        TestUser outsider = registerVerifiedUser("Outsider");
        long itemId = listItem(seller);
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"),
                Map.of("itemId", itemId))))).path("id").asLong();

        AssistantTools.Outcome mine = tools.run(buyer.id(), "get_my_deal", Map.of("exchangeId", requestId));
        assertThat(mine.data().toString()).contains("buyer/receiver").doesNotContain(seller.email());
        AssistantTools.Outcome notMine = tools.run(outsider.id(), "get_my_deal", Map.of("exchangeId", requestId));
        assertThat(notMine.data().toString()).contains("error");
    }

    @Test
    void staffNotesFollowTheSameAccessRules() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                "categoryId", 2, "title", "Đèn bàn", "description", "Còn sáng",
                "itemType", "GIVEAWAY", "condition", "USED"))))).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"),
                Map.of("itemId", itemId))))).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/received", requestId))).andExpect(status().isOk());
        long reviewId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests/{id}/reviews", requestId),
                Map.of("rating", 1, "comment", "Đèn không sáng, người cho thái độ tệ", "lowRatingReason", "DAMAGED_OR_FAKE")))))
                .path("id").asLong();
        mockMvc.perform(as(buyer, withJson(post("/api/reviews/{id}/messages", reviewId),
                Map.of("content", "Cho mình 100k mình xóa đánh giá")))).andExpect(status().isCreated());

        mockMvc.perform(as(buyer, post("/api/moderation/ai/users/{id}/summary", seller.id()))).andExpect(status().isForbidden());
        mockMvc.perform(as(moderator, post("/api/moderation/ai/users/{id}/summary", buyer.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.userId").value(buyer.id()));

        // The private thread is read only after someone asked the moderators
        mockMvc.perform(as(moderator, post("/api/moderation/ai/reviews/{id}/analysis", reviewId))).andExpect(status().isForbidden());
        mockMvc.perform(as(seller, withJson(post("/api/reviews/{id}/mediation", reviewId),
                Map.of("reason", "EXTORTION", "message", "Người mua đòi 100k để xóa đánh giá")))).andExpect(status().isOk());
        mockMvc.perform(as(moderator, post("/api/moderation/ai/reviews/{id}/analysis", reviewId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.privateMessages[0].from").value("writer"))
                .andExpect(jsonPath("$.facts.privateMessages[0].text").value("Cho mình 100k mình xóa đánh giá"))
                .andExpect(jsonPath("$.facts.requestsToModerators[0].reason").value("REVIEW_EXTORTION"))
                .andExpect(jsonPath("$.facts.flags.itemComplaintWithoutReportedProblem").value(true));
        Integer audited = jdbcTemplate.queryForObject(
                "select count(*) from audit_logs where actor_id = ? and action = 'REVIEW_THREAD_VIEWED' and target_id = ?",
                Integer.class, moderator.id(), reviewId);
        assertThat(audited).isEqualTo(1);

        long reportId = jdbcTemplate.queryForObject("select id from reports where target_review_id = ?", Long.class, reviewId);
        mockMvc.perform(as(moderator, post("/api/moderation/ai/reports/{id}/triage", reportId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.report.reason").value("REVIEW_EXTORTION"))
                .andExpect(jsonPath("$.facts.reportedUser.userId").value(buyer.id()));
    }
}
