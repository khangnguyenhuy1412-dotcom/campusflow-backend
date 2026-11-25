package com.campusflow.favorite;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FavoritesIntegrationTest extends IntegrationTest {

    private long createItem(TestUser owner, String title) throws Exception {
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), Map.of(
                        "categoryId", 1, "title", title, "description", "Còn tốt",
                        "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void studentSavesListsAndRemovesItems() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        // Saving only needs an account, not a verified email (it affects nobody else)
        TestUser saver = registerUser("Saver");
        long first = createItem(owner, "Giáo trình Giải tích 1");
        long second = createItem(owner, "Giáo trình Vật lý đại cương");

        mockMvc.perform(as(saver, put("/api/users/me/favorites/{id}", first))).andExpect(status().isNoContent());
        mockMvc.perform(as(saver, put("/api/users/me/favorites/{id}", second))).andExpect(status().isNoContent());
        // Saving twice keeps one entry
        mockMvc.perform(as(saver, put("/api/users/me/favorites/{id}", first))).andExpect(status().isNoContent());

        mockMvc.perform(as(saver, get("/api/users/me/favorites")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                // Most recently saved first
                .andExpect(jsonPath("$.content[0].id").value(second))
                .andExpect(jsonPath("$.content[1].id").value(first));
        mockMvc.perform(as(saver, get("/api/users/me/favorites/ids")))
                .andExpect(jsonPath("$.length()").value(2));

        mockMvc.perform(as(saver, delete("/api/users/me/favorites/{id}", first))).andExpect(status().isNoContent());
        mockMvc.perform(as(saver, delete("/api/users/me/favorites/{id}", first))).andExpect(status().isNoContent());
        mockMvc.perform(as(saver, get("/api/users/me/favorites")))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(second));
    }

    @Test
    void hiddenItemsDropOutAndCannotBeSaved() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser saver = registerVerifiedUser("Saver");
        long itemId = createItem(owner, "Quạt bàn mini");
        mockMvc.perform(as(saver, put("/api/users/me/favorites/{id}", itemId))).andExpect(status().isNoContent());

        mockMvc.perform(as(owner, post("/api/items/{id}/hide", itemId))).andExpect(status().isOk());
        mockMvc.perform(as(saver, get("/api/users/me/favorites")))
                .andExpect(jsonPath("$.totalElements").value(0));

        TestUser other = registerVerifiedUser("Other");
        mockMvc.perform(as(other, put("/api/users/me/favorites/{id}", itemId))).andExpect(status().isNotFound());
    }

    @Test
    void ownItemsCannotBeSavedAndLoginIsRequired() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        long itemId = createItem(owner, "Bàn học gấp gọn");

        mockMvc.perform(as(owner, put("/api/users/me/favorites/{id}", itemId))).andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/users/me/favorites/{id}", itemId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/me/favorites")).andExpect(status().isUnauthorized());
    }
}
