package com.campusflow.dispute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Two-sided evidence and complaints after a deal, e.g. about counterfeit goods. */
class DisputeIntegrationTest extends IntegrationTest {

    private record Deal(TestUser seller, TestUser buyer, long requestId) {
    }

    private static byte[] mp4Bytes(int seed) {
        byte[] content = new byte[512];
        content[3] = 0x20;
        System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, content, 4, 8);
        content[100] = (byte) seed;
        return content;
    }

    private MockMultipartHttpServletRequestBuilder upload(TestUser user, String url, long id, byte[] content, String caption) {
        MockMultipartHttpServletRequestBuilder request = multipart(url, id);
        request.file(new MockMultipartFile("file", "clip.mp4", "video/mp4", content));
        if (caption != null) {
            request.param("caption", caption);
        }
        request.header("Authorization", "Bearer " + user.accessToken());
        return request;
    }

    private Deal acceptedDeal() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Tai nghe AirPods Pro", "description", "Chính hãng",
                        "itemType", "SALE", "price", 2500000, "condition", "LIKE_NEW"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        return new Deal(seller, buyer, requestId);
    }

    private void complete(Deal deal) throws Exception {
        // The web app needs completedAt to show the 3-day complaint window
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/complete", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedAt").isNotEmpty());
    }

    @Test
    void counterfeitComplaintWithEvidenceFromBothSidesIsDecidedByAModerator() throws Exception {
        Deal deal = acceptedDeal();
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);

        // The seller films the packing before the hand-over
        byte[] packing = mp4Bytes(1);
        JsonNode sellerVideo = read(mockMvc.perform(upload(deal.seller(), "/api/exchange-requests/{id}/evidence", deal.requestId(), packing, "Đóng gói, còn seal"))
                .andExpect(status().isCreated()));
        assertThat(sellerVideo.path("party").asString()).isEqualTo("SELLER");
        assertThat(sellerVideo.path("sha256").asString())
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(packing)));

        // Complaints only after completion
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/dispute", deal.requestId()),
                        Map.of("reason", "COUNTERFEIT", "description", "Tai nghe là hàng nhái, không kết nối được"))))
                .andExpect(status().isConflict());
        complete(deal);

        mockMvc.perform(upload(deal.buyer(), "/api/exchange-requests/{id}/evidence", deal.requestId(), mp4Bytes(2), "Video mở hộp"))
                .andExpect(status().isCreated());
        // Only the buyer opens complaints
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/dispute", deal.requestId()),
                        Map.of("reason", "OTHER", "description", "Người bán không thể tự khiếu nại"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/dispute", deal.requestId()),
                        Map.of("reason", "COUNTERFEIT", "description", "Tai nghe là hàng nhái, không kết nối được"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"));
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/dispute", deal.requestId()),
                        Map.of("reason", "COUNTERFEIT", "description", "Khiếu nại lần hai"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.seller(), get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("DISPUTE_OPENED"));

        // The seller answers once and adds more evidence while the complaint is open
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/dispute/response", deal.requestId()),
                        Map.of("response", "Hàng chính hãng, video đóng gói có số serial"))))
                .andExpect(status().isOk());
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/dispute/response", deal.requestId()),
                        Map.of("response", "Trả lời lần hai"))))
                .andExpect(status().isConflict());

        long disputeId = read(mockMvc.perform(as(moderator, get("/api/moderation/disputes").param("status", "OPEN"))))
                .path("content").get(0).path("id").asLong();
        JsonNode detail = read(mockMvc.perform(as(moderator, get("/api/moderation/disputes/{id}", disputeId))));
        assertThat(detail.path("evidence")).hasSize(2);
        // The packing video predates the complaint; the unboxing video too (uploaded before opening it)
        assertThat(detail.path("evidence").get(0).path("beforeDispute").asBoolean()).isTrue();
        assertThat(detail.path("sellerResponse").asString()).contains("serial");

        mockMvc.perform(as(deal.buyer(), withJson(post("/api/moderation/disputes/{id}/resolve", disputeId), Map.of("buyerWins", true))))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/disputes/{id}/resolve", disputeId),
                        Map.of("buyerWins", false, "note", "Video đóng gói cho thấy hàng còn seal"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED_FOR_SELLER"));
        mockMvc.perform(as(deal.buyer(), get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("DISPUTE_RESOLVED"));
    }

    @Test
    void complaintWindowClosesAfterThreeDays() throws Exception {
        Deal deal = acceptedDeal();
        complete(deal);
        jdbcTemplate.update("update exchange_requests set completed_at = date_sub(now(), interval 4 day) where id = ?", deal.requestId());

        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/dispute", deal.requestId()),
                        Map.of("reason", "DAMAGED", "description", "Màn hình bị trầy rất nhiều"))))
                .andExpect(status().isConflict());
        mockMvc.perform(upload(deal.buyer(), "/api/exchange-requests/{id}/evidence", deal.requestId(), mp4Bytes(3), null))
                .andExpect(status().isConflict());

        TestUser stranger = registerVerifiedUser("Stranger");
        mockMvc.perform(as(stranger, get("/api/exchange-requests/{id}/evidence", deal.requestId()))).andExpect(status().isNotFound());
    }

    @Test
    void reportersAttachEvidenceToCounterfeitReports() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser reporter = registerVerifiedUser("Reporter");
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Giày Nike Air Force rep 1:1", "description", "Giống thật 99%",
                        "itemType", "SALE", "price", 400000, "condition", "NEW"))))).path("id").asLong();
        long reportId = read(mockMvc.perform(as(reporter, withJson(post("/api/reports"),
                        Map.of("targetType", "ITEM", "targetId", itemId, "reason", "COUNTERFEIT", "details", "Hàng nhái"))))
                .andExpect(status().isCreated())).path("id").asLong();

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(upload(reporter, "/api/reports/{id}/evidence", reportId, mp4Bytes(10 + i), null)).andExpect(status().isCreated());
        }
        mockMvc.perform(upload(reporter, "/api/reports/{id}/evidence", reportId, mp4Bytes(20), null)).andExpect(status().isConflict());
        mockMvc.perform(upload(seller, "/api/reports/{id}/evidence", reportId, mp4Bytes(21), null)).andExpect(status().isNotFound());

        mockMvc.perform(as(moderator, get("/api/moderation/reports/{id}/evidence", reportId)))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].party").value("REPORTER"));
    }
}
