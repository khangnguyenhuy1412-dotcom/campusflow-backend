package com.campusflow.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.item.service.ItemLifecycleService;
import com.campusflow.support.IntegrationTest;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Bumping, view counting, automatic hiding of stale listings and the personal stats page. */
class ItemLifecycleIntegrationTest extends IntegrationTest {

    @Autowired
    private ItemLifecycleService lifecycleService;

    private long createItem(TestUser owner, String title) throws Exception {
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", title, "description", "Dùng tốt",
                        "itemType", "SALE", "price", 50000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private void ageBump(long itemId, int days) {
        jdbcTemplate.update("update items set bumped_at = date_sub(now(), interval ? day) where id = ?", days, itemId);
    }

    @Test
    void ownerBumpsAListingToTheTopOncePerDay() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser other = registerVerifiedUser("Other");
        String unique = "Bump" + System.nanoTime();
        long older = createItem(owner, unique + " đèn học");
        long newer = createItem(owner, unique + " ấm siêu tốc");
        ageBump(older, 2);

        mockMvc.perform(get("/api/items").param("keyword", unique).param("sort", "NEWEST"))
                .andExpect(jsonPath("$.content[0].id").value(newer));

        // Just posted: the 24h cooldown applies
        mockMvc.perform(as(owner, post("/api/items/{id}/bump", newer))).andExpect(status().isConflict());
        mockMvc.perform(as(other, post("/api/items/{id}/bump", older))).andExpect(status().isForbidden());
        // Timestamps have second precision: make sure the bump is clearly later than the other listing
        ageBump(newer, 1);
        mockMvc.perform(as(owner, post("/api/items/{id}/bump", older))).andExpect(status().isOk());

        mockMvc.perform(get("/api/items").param("keyword", unique).param("sort", "NEWEST"))
                .andExpect(jsonPath("$.content[0].id").value(older));
        mockMvc.perform(as(owner, post("/api/items/{id}/bump", older))).andExpect(status().isConflict());
    }

    @Test
    void viewsAreCountedOncePerViewerAndNotForTheOwner() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser viewer = registerVerifiedUser("Viewer");
        TestUser saver = registerVerifiedUser("Saver");
        long itemId = createItem(owner, "Nồi cơm điện mini");

        mockMvc.perform(as(owner, get("/api/items/{id}", itemId))).andExpect(status().isOk());
        mockMvc.perform(as(viewer, get("/api/items/{id}", itemId))).andExpect(status().isOk());
        mockMvc.perform(as(viewer, get("/api/items/{id}", itemId))).andExpect(status().isOk());
        mockMvc.perform(as(saver, put("/api/users/me/favorites/{id}", itemId))).andExpect(status().isNoContent());

        mockMvc.perform(as(owner, get("/api/items/{id}", itemId)))
                .andExpect(jsonPath("$.viewCount").value(1))
                .andExpect(jsonPath("$.favoriteCount").value(1));
    }

    @Test
    void staleListingsAreHiddenAndOwnersToldUntilShownAgain() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        long stale = createItem(owner, "Bàn phím cơ cũ");
        long fresh = createItem(owner, "Chuột không dây");
        ageBump(stale, 61);

        int hidden = lifecycleService.hideStaleListings(Instant.now());
        assertThat(hidden).isGreaterThanOrEqualTo(1);

        mockMvc.perform(as(owner, get("/api/items/{id}", stale))).andExpect(jsonPath("$.status").value("HIDDEN"));
        mockMvc.perform(as(owner, get("/api/items/{id}", fresh))).andExpect(jsonPath("$.status").value("AVAILABLE"));
        mockMvc.perform(as(owner, get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("ITEM_EXPIRED"));

        // Showing it again refreshes it, so the next nightly run leaves it alone
        mockMvc.perform(as(owner, post("/api/items/{id}/show", stale))).andExpect(status().isOk());
        lifecycleService.hideStaleListings(Instant.now());
        mockMvc.perform(as(owner, get("/api/items/{id}", stale))).andExpect(jsonPath("$.status").value("AVAILABLE"));
    }

    @Test
    void studentSeesTheirOwnStats() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser viewer = registerVerifiedUser("Viewer");
        long first = createItem(owner, "Sách TOEIC");
        long second = createItem(owner, "Ô dù gấp");
        mockMvc.perform(as(owner, post("/api/items/{id}/hide", second))).andExpect(status().isOk());
        mockMvc.perform(as(viewer, get("/api/items/{id}", first))).andExpect(status().isOk());
        mockMvc.perform(as(viewer, put("/api/users/me/favorites/{id}", first))).andExpect(status().isNoContent());

        mockMvc.perform(as(owner, get("/api/users/me/stats")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listingsByStatus.available").value(1))
                .andExpect(jsonPath("$.listingsByStatus.hidden").value(1))
                .andExpect(jsonPath("$.totalViews").value(1))
                .andExpect(jsonPath("$.totalFavorites").value(1))
                .andExpect(jsonPath("$.exchangesAsOwner").value(0))
                .andExpect(jsonPath("$.reviewCount").value(0));
        mockMvc.perform(get("/api/users/me/stats")).andExpect(status().isUnauthorized());
    }
}
