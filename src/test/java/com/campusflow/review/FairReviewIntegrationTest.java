package com.campusflow.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Fair reviews: explained low ratings, talking it over, editing after a fix, mediation and weights. */
class FairReviewIntegrationTest extends IntegrationTest {

    private record Deal(TestUser seller, TestUser buyer, long requestId) {
    }

    private Deal completedDeal() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                "categoryId", 2, "title", "Quạt bàn", "description", "Còn chạy tốt",
                "itemType", "GIVEAWAY", "condition", "USED"))))).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"),
                Map.of("itemId", itemId))))).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/received", requestId))).andExpect(status().isOk());
        return new Deal(seller, buyer, requestId);
    }

    @Test
    void lowRatingIsExplainedTalkedOverAndRaisedAfterTheFix() throws Exception {
        Deal deal = completedDeal();
        TestUser outsider = registerVerifiedUser("Outsider");

        // 1-2 stars need a reason and a real explanation
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/reviews", deal.requestId()),
                Map.of("rating", 1, "comment", "Tệ")))).andExpect(status().isBadRequest());
        long reviewId = read(mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/reviews", deal.requestId()),
                        Map.of("rating", 2, "comment", "Quạt kêu rất to, không như mô tả", "lowRatingReason", "NOT_AS_DESCRIBED"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.dealKind").value("IN_PERSON"))
                .andExpect(jsonPath("$.lowRatingReason").value("NOT_AS_DESCRIBED"))
                .andExpect(jsonPath("$.editsLeft").value(2))).path("id").asLong();

        mockMvc.perform(as(deal.seller(), get("/api/exchange-requests/{id}/reviews", deal.requestId())))
                .andExpect(jsonPath("$[0].id").value(reviewId));
        mockMvc.perform(as(outsider, get("/api/exchange-requests/{id}/reviews", deal.requestId())))
                .andExpect(status().isNotFound());

        // The two sides talk privately; nobody else can read or write
        mockMvc.perform(as(deal.seller(), withJson(post("/api/reviews/{id}/messages", reviewId),
                Map.of("content", "Xin lỗi bạn, mình gửi lại 50k nhé?")))).andExpect(status().isCreated());
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/reviews/{id}/messages", reviewId),
                Map.of("content", "Ok, mình nhận được rồi, cảm ơn.")))).andExpect(status().isCreated());
        mockMvc.perform(as(outsider, get("/api/reviews/{id}/messages", reviewId))).andExpect(status().isNotFound());
        mockMvc.perform(as(deal.buyer(), get("/api/reviews/{id}/messages", reviewId)))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].senderName").value("Seller"));
        assertThat(notificationTypes(deal.buyer())).contains("REVIEW_MESSAGE");

        // Only the writer marks it settled, then the rating can only go up
        mockMvc.perform(as(deal.seller(), post("/api/reviews/{id}/resolve", reviewId))).andExpect(status().isForbidden());
        mockMvc.perform(as(deal.buyer(), post("/api/reviews/{id}/resolve", reviewId)))
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
        mockMvc.perform(as(deal.buyer(), withJson(put("/api/reviews/{id}", reviewId),
                Map.of("rating", 1, "comment", "Thật ra quạt còn hỏng nút nữa", "lowRatingReason", "DAMAGED_OR_FAKE"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.buyer(), withJson(put("/api/reviews/{id}", reviewId),
                        Map.of("rating", 5, "comment", "Người bán đã đền bù, rất có trách nhiệm"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rating").value(5))
                .andExpect(jsonPath("$.editCount").value(1))
                .andExpect(jsonPath("$.editsLeft").value(1));
        assertThat(notificationTypes(deal.seller())).contains("REVIEW_UPDATED");

        mockMvc.perform(get("/api/users/{id}", deal.seller().id()))
                .andExpect(jsonPath("$.reviewBreakdown.inPerson").value(1))
                .andExpect(jsonPath("$.reviewBreakdown.viaCampusflow").value(0))
                // (2 * 4.0 + 0.5 * 5) / 2.5
                .andExpect(jsonPath("$.reputationScore").value(4.2));
    }

    @Test
    void extortionGoesToModeratorsWhoSeeFlagsHistoryAndTheAuditedThread() throws Exception {
        Deal deal = completedDeal();
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        long reviewId = read(mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/reviews", deal.requestId()),
                        Map.of("rating", 1, "comment", "Quạt hỏng hoàn toàn, không chạy được", "lowRatingReason", "DAMAGED_OR_FAKE"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/reviews/{id}/messages", reviewId),
                Map.of("content", "Chuyển mình 200k thì mình sửa thành 5 sao")))).andExpect(status().isCreated());

        // Before anyone asks the moderators, staff cannot read the private thread
        mockMvc.perform(as(moderator, get("/api/moderation/reviews/{id}/messages", reviewId))).andExpect(status().isForbidden());

        // The writer cannot claim extortion; the reviewed person can
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/reviews/{id}/mediation", reviewId),
                Map.of("reason", "EXTORTION", "message", "Mình bị đòi tiền")))).andExpect(status().isBadRequest());
        mockMvc.perform(as(deal.seller(), withJson(post("/api/reviews/{id}/mediation", reviewId),
                        Map.of("reason", "EXTORTION", "message", "Người mua đòi 200k để sửa đánh giá"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.underReview").value(true));
        mockMvc.perform(as(deal.seller(), withJson(post("/api/reviews/{id}/mediation", reviewId),
                Map.of("reason", "EXTORTION", "message", "Gửi lại lần nữa cho chắc")))).andExpect(status().isConflict());
        mockMvc.perform(get("/api/users/{id}/reviews", deal.seller().id()))
                .andExpect(jsonPath("$.content[0].underReview").value(true));

        JsonNode open = read(mockMvc.perform(as(moderator, get("/api/moderation/reports").param("status", "OPEN"))));
        JsonNode report = open.path("content").valueStream()
                .filter(r -> r.path("targetReviewId").asLong() == reviewId).findFirst().orElseThrow();
        assertThat(report.path("reason").asString()).isEqualTo("REVIEW_EXTORTION");
        assertThat(report.path("targetUser").path("id").asLong()).isEqualTo(deal.buyer().id());

        // Staff view: flags (no problem was reported before the item complaint) and the reviewer's habits
        mockMvc.perform(as(moderator, get("/api/moderation/reviews/{id}", reviewId)))
                .andExpect(jsonPath("$.contradictsDeal").value(true))
                .andExpect(jsonPath("$.reviewsGiven").value(1))
                .andExpect(jsonPath("$.lowRatingsGiven").value(1))
                .andExpect(jsonPath("$.messageCount").value(1));
        mockMvc.perform(as(moderator, get("/api/moderation/reviews/{id}/messages", reviewId)))
                .andExpect(jsonPath("$[0].content").value("Chuyển mình 200k thì mình sửa thành 5 sao"));
        mockMvc.perform(as(deal.buyer(), get("/api/moderation/reviews/{id}", reviewId))).andExpect(status().isForbidden());
        Integer audited = jdbcTemplate.queryForObject(
                "select count(*) from audit_logs where actor_id = ? and action = 'REVIEW_THREAD_VIEWED' and target_id = ?",
                Integer.class, moderator.id(), reviewId);
        assertThat(audited).isEqualTo(1);

        // Keep the review but make it count less; closing the report removes the label
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/reviews/{id}/weight", reviewId),
                Map.of("reduced", true, "note", "Có dấu hiệu tống tiền")))).andExpect(status().isNoContent());
        mockMvc.perform(as(moderator, get("/api/moderation/reviews/{id}", reviewId)))
                .andExpect(jsonPath("$.weightReduced").value(true))
                .andExpect(jsonPath("$.weight").value(0.125));
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/reports/{id}/resolve", report.path("id").asLong()),
                Map.of("action", "NONE", "note", "Đã giảm trọng số đánh giá")))).andExpect(status().isOk());
        mockMvc.perform(get("/api/users/{id}/reviews", deal.seller().id()))
                .andExpect(jsonPath("$.content[0].underReview").value(false));
    }

    private List<String> notificationTypes(TestUser user) throws Exception {
        return read(mockMvc.perform(as(user, get("/api/notifications").param("size", "50"))))
                .path("content").findValuesAsString("type");
    }
}
