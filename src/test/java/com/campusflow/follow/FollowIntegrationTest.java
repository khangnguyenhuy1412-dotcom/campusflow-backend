package com.campusflow.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FollowIntegrationTest extends IntegrationTest {

    private long list(TestUser seller, String title) throws Exception {
        return read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 4, "title", title, "description", "Dọn phòng trọ",
                        "itemType", "SALE", "price", 70000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    /** The follower notification is sent in the background after commit. */
    private long countFollowNotifications(TestUser user) throws InterruptedException {
        long count = 0;
        Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (Instant.now().isBefore(deadline)) {
            count = jdbcTemplate.queryForObject(
                    "select count(*) from notifications where recipient_id = ? and type = 'FOLLOWED_SELLER_LISTED'", Long.class, user.id());
            if (count > 0) {
                return count;
            }
            Thread.sleep(200);
        }
        return count;
    }

    @Test
    void followersHearAboutNewListings() throws Exception {
        TestUser seller = registerVerifiedUser("Graduate");
        TestUser follower = registerUser("Fan");
        TestUser other = registerVerifiedUser("Other");

        mockMvc.perform(as(follower, put("/api/users/{id}/follow", seller.id()))).andExpect(status().isNoContent());
        mockMvc.perform(as(follower, put("/api/users/{id}/follow", seller.id()))).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/users/{id}", seller.id())).andExpect(jsonPath("$.followerCount").value(1));
        mockMvc.perform(as(follower, get("/api/users/me/following/ids"))).andExpect(jsonPath("$[0]").value(seller.id()));
        mockMvc.perform(as(follower, get("/api/users/me/following")))
                .andExpect(jsonPath("$.content[0].fullName").value("Graduate"));

        list(seller, "Kệ sách 3 tầng");
        assertThat(countFollowNotifications(follower)).isEqualTo(1);
        assertThat(countFollowNotifications(other)).isZero();

        mockMvc.perform(as(follower, delete("/api/users/{id}/follow", seller.id()))).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/users/{id}", seller.id())).andExpect(jsonPath("$.followerCount").value(0));
    }

    @Test
    void selfFollowsBlocksAndAnonymousUsersAreRefused() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser blocked = registerVerifiedUser("Blocked");
        mockMvc.perform(as(seller, put("/api/users/{id}/follow", seller.id()))).andExpect(status().isBadRequest());
        mockMvc.perform(as(seller, post("/api/blocks/{id}", blocked.id()))).andExpect(status().isNoContent());
        mockMvc.perform(as(blocked, put("/api/users/{id}/follow", seller.id()))).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/users/{id}/follow", seller.id())).andExpect(status().isUnauthorized());
        mockMvc.perform(as(seller, put("/api/users/{id}/follow", 999_999_999L))).andExpect(status().isNotFound());
    }
}
