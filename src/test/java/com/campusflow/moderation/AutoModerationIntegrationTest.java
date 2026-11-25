package com.campusflow.moderation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The keyword filter on real endpoints, with the keywords seeded by V19 and managed by an admin. */
class AutoModerationIntegrationTest extends IntegrationTest {

    private static Map<String, Object> item(String title, String description) {
        return Map.of("categoryId", 2, "title", title, "description", description,
                "itemType", "SALE", "price", 100000, "condition", "USED");
    }

    @Test
    void blockedWordsAreRefusedEverywhere() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        mockMvc.perform(as(seller, withJson(post("/api/items"), item("Bán thuốc lắc", "Hàng chuẩn"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("thuốc lắc")));

        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), item("Máy tính bỏ túi", "Còn tốt"))))
                .andExpect(status().isCreated())).path("id").asLong();
        // Editing a clean listing into a forbidden one is refused too
        mockMvc.perform(as(seller, withJson(put("/api/items/{id}", itemId), item("Máy tính bỏ túi", "Nhận thi hộ môn Toán"))))
                .andExpect(status().isBadRequest());

        TestUser buyer = registerVerifiedUser("Buyer");
        mockMvc.perform(as(buyer, withJson(post("/api/items/{id}/comments", itemId), Map.of("content", "đồ lồn"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(buyer, withJson(post("/api/wanted-posts"), Map.of(
                        "title", "Cần mua bằng giả", "keywords", "bang", "sameUniversityOnly", false))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void suspiciousWordsArePublishedButQueuedForModerators() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        String title = "Laptop cũ " + System.nanoTime();
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"),
                        item(title, "Bạn chuyển khoản trước giúp mình nhé"))))
                .andExpect(status().isCreated())).path("id").asLong();
        // Editing again does not pile up more automatic reports
        mockMvc.perform(as(seller, withJson(put("/api/items/{id}", itemId), item(title, "Đặt cọc trước 50%"))))
                .andExpect(status().isOk());

        JsonNode queue = read(mockMvc.perform(as(moderator, get("/api/moderation/reports").param("status", "OPEN").param("size", "50"))));
        List<JsonNode> reports = new ArrayList<>();
        queue.path("content").forEach(report -> {
            if (report.path("targetItemId").asLong() == itemId) {
                reports.add(report);
            }
        });
        assertThat(reports).hasSize(1);
        assertThat(reports.getFirst().path("automatic").asBoolean()).isTrue();
        assertThat(reports.getFirst().path("reporter").isNull()).isTrue();
        assertThat(reports.getFirst().path("reason").asString()).isEqualTo("SCAM");
        assertThat(reports.getFirst().path("details").asString()).contains("chuyển khoản trước");
    }

    @Test
    void adminsManageTheKeywordListAndItAppliesImmediately() throws Exception {
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        TestUser seller = registerVerifiedUser("Seller");
        String word = "hàng cấm thử " + System.nanoTime() % 100000;

        long id = read(mockMvc.perform(as(admin, withJson(post("/api/admin/banned-keywords"),
                        Map.of("phrase", word, "action", "BLOCK", "reason", "PROHIBITED_ITEM"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(admin, withJson(post("/api/admin/banned-keywords"),
                        Map.of("phrase", word.toUpperCase(), "action", "FLAG", "reason", "SPAM"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(seller, withJson(post("/api/items"), item("Bán " + word, "Mô tả"))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(as(admin, delete("/api/admin/banned-keywords/{id}", id))).andExpect(status().isNoContent());
        mockMvc.perform(as(seller, withJson(post("/api/items"), item("Bán " + word, "Mô tả"))))
                .andExpect(status().isCreated());

        mockMvc.perform(as(seller, get("/api/admin/banned-keywords"))).andExpect(status().isForbidden());
    }
}
