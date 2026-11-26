package com.campusflow.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;

/** Scam warnings in chat: suspicious words and outside links are pointed out, never blocked. */
class ChatSafetyIntegrationTest extends IntegrationTest {

    private long conversation(TestUser seller, TestUser buyer) throws Exception {
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Loa bluetooth JBL", "description", "Âm to",
                        "itemType", "SALE", "price", 300000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        return read(mockMvc.perform(as(buyer, withJson(post("/api/conversations"), Map.of("itemId", itemId)))))
                .path("id").asLong();
    }

    @Test
    void suspiciousMessagesAreDeliveredWithWarnings() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long id = conversation(seller, buyer);

        mockMvc.perform(as(seller, withJson(post("/api/conversations/{id}/messages", id),
                        Map.of("content", "Bạn chuyển khoản trước giúp mình, thanh toán ở https://bit.ly/abc nhé"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.warnings", Matchers.containsInAnyOrder("SUSPICIOUS_WORDS", "EXTERNAL_LINK")));
        mockMvc.perform(as(seller, withJson(post("/api/conversations/{id}/messages", id),
                        Map.of("content", "Hẹn bạn 5h chiều ở thư viện nhé"))))
                .andExpect(jsonPath("$.warnings.length()").value(0));

        // Warnings are recomputed when the history is loaded, newest first
        mockMvc.perform(as(buyer, get("/api/conversations/{id}/messages", id)))
                .andExpect(jsonPath("$[0].warnings.length()").value(0))
                .andExpect(jsonPath("$[1].warnings.length()").value(2));
    }

    @Test
    void readersSeeWhetherTheOtherPersonIsNewAndHasVerifiedDeals() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long id = conversation(seller, buyer);

        mockMvc.perform(as(buyer, get("/api/conversations/{id}/safety", id)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newAccount").value(true))
                .andExpect(jsonPath("$.verifiedDeals").value(0));

        jdbcTemplate.update("update users set created_at = date_sub(now(), interval 60 day) where id = ?", seller.id());
        mockMvc.perform(as(buyer, get("/api/conversations/{id}/safety", id)))
                .andExpect(jsonPath("$.newAccount").value(false));

        TestUser stranger = registerVerifiedUser("Stranger");
        mockMvc.perform(as(stranger, get("/api/conversations/{id}/safety", id))).andExpect(status().isNotFound());
    }
}
