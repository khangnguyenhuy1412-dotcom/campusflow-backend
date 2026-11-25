package com.campusflow.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Price suggestions and similar listings, on a fresh category so other tests' data does not interfere. */
class PricingIntegrationTest extends IntegrationTest {

    private long newCategory(String slug) {
        jdbcTemplate.update("insert into categories (name, slug) values (?, ?)", "Thử giá " + slug, slug);
        return jdbcTemplate.queryForObject("select id from categories where slug = ?", Long.class, slug);
    }

    private long sell(TestUser owner, long categoryId, String title, int price, String condition) throws Exception {
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), Map.of(
                        "categoryId", categoryId, "title", title, "description", "Mô tả",
                        "itemType", "SALE", "price", price, "condition", condition))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private void completeSale(TestUser seller, long itemId, Integer offer) throws Exception {
        TestUser buyer = registerVerifiedUser("Buyer");
        Map<String, Object> body = offer == null ? Map.of("itemId", itemId) : Map.of("itemId", itemId, "offerPrice", offer);
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), body)))).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/complete", requestId))).andExpect(status().isOk());
    }

    @Test
    void suggestionsPreferWhatPeopleActuallyPaid() throws Exception {
        long category = newCategory("thu-gia-" + System.nanoTime());
        TestUser seller = registerVerifiedUser("Seller");

        mockMvc.perform(get("/api/items/price-suggestion").param("categoryId", String.valueOf(category)))
                .andExpect(jsonPath("$.basis").value("NONE"))
                .andExpect(jsonPath("$.median").doesNotExist());

        // Two open listings only: the advice is based on asking prices
        sell(seller, category, "Quạt đứng", 200000, "USED");
        sell(seller, category, "Quạt bàn", 300000, "USED");
        mockMvc.perform(get("/api/items/price-suggestion").param("categoryId", String.valueOf(category)).param("condition", "USED"))
                .andExpect(jsonPath("$.basis").value("MIXED"))
                .andExpect(jsonPath("$.listedCount").value(2))
                .andExpect(jsonPath("$.median").value(250000));

        // Three completed sales: only real prices count, and a negotiated price wins over the listing price
        completeSale(seller, sell(seller, category, "Quạt hộp", 150000, "USED"), 120000);
        completeSale(seller, sell(seller, category, "Quạt mini", 100000, "USED"), null);
        completeSale(seller, sell(seller, category, "Quạt sạc", 180000, "USED"), null);
        mockMvc.perform(get("/api/items/price-suggestion").param("categoryId", String.valueOf(category)).param("condition", "USED"))
                .andExpect(jsonPath("$.basis").value("COMPLETED"))
                .andExpect(jsonPath("$.sameCondition").value(true))
                .andExpect(jsonPath("$.completedCount").value(3))
                .andExpect(jsonPath("$.min").value(100000))
                .andExpect(jsonPath("$.median").value(120000))
                .andExpect(jsonPath("$.max").value(180000));

        // No NEW items: falls back to the whole category instead of giving up
        mockMvc.perform(get("/api/items/price-suggestion").param("categoryId", String.valueOf(category)).param("condition", "NEW"))
                .andExpect(jsonPath("$.sameCondition").value(false))
                .andExpect(jsonPath("$.median").value(120000));
    }

    @Test
    void similarListingsShareTitleWordsAndNeverIncludeTheItemItself() throws Exception {
        long category = newCategory("thu-tuong-tu-" + System.nanoTime());
        TestUser seller = registerVerifiedUser("Seller");
        long item = sell(seller, category, "Giáo trình Giải tích 1", 80000, "USED");
        long close = sell(seller, category, "Bán giáo trình giải tích 2", 90000, "USED");
        long sameWordsFarPrice = sell(seller, category, "Giải tích nâng cao", 500000, "USED");
        sell(seller, category, "Bình nước giữ nhiệt", 85000, "USED");

        JsonNode similar = read(mockMvc.perform(get("/api/items/{id}/similar", item).param("size", "3"))
                .andExpect(status().isOk()));
        assertThat(similar).hasSize(3);
        assertThat(similar.get(0).path("id").asLong()).isEqualTo(close);
        assertThat(similar.get(1).path("id").asLong()).isEqualTo(sameWordsFarPrice);
        similar.forEach(node -> assertThat(node.path("id").asLong()).isNotEqualTo(item));
    }
}
