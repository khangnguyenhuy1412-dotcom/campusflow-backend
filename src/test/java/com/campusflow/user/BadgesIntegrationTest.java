package com.campusflow.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class BadgesIntegrationTest extends IntegrationTest {

    private long giveAway(TestUser giver, TestUser receiver, boolean confirmWithQr) throws Exception {
        long itemId = read(mockMvc.perform(as(giver, withJson(post("/api/items"), Map.of(
                        "categoryId", 1, "title", "Sách cũ tặng lại", "description", "Miễn phí",
                        "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        if (confirmWithQr) {
            String code = read(mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/handover-code", requestId))))
                    .path("code").asString();
            mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests/{id}/confirm-handover", requestId), Map.of("code", code))))
                    .andExpect(status().isOk());
        } else {
            mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/complete", requestId))).andExpect(status().isOk());
        }
        return requestId;
    }

    private JsonNode badge(TestUser user, String code) throws Exception {
        JsonNode badges = read(mockMvc.perform(get("/api/users/{id}/badges", user.id())).andExpect(status().isOk()));
        for (JsonNode badge : badges) {
            if (badge.path("code").asString().equals(code)) {
                return badge;
            }
        }
        throw new AssertionError("No badge " + code);
    }

    @Test
    void generousGiverNeedsThreeQrConfirmedGiftsToDifferentPeople() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser first = registerVerifiedUser("First");
        TestUser second = registerVerifiedUser("Second");

        assertThat(badge(giver, "FIRST_DEAL").path("earned").asBoolean()).isFalse();

        giveAway(giver, first, true);
        giveAway(giver, first, true);
        // A deal closed without the meetup code does not count
        giveAway(giver, second, false);
        JsonNode generous = badge(giver, "GENEROUS_GIVER");
        assertThat(generous.path("earned").asBoolean()).isFalse();
        assertThat(generous.path("progress").asInt()).isEqualTo(2);
        assertThat(badge(giver, "FIRST_DEAL").path("earned").asBoolean()).isTrue();

        giveAway(giver, second, true);
        assertThat(badge(giver, "GENEROUS_GIVER").path("earned").asBoolean()).isTrue();
        assertThat(badge(giver, "ECO_HERO").path("progress").asInt()).isEqualTo(3);
        // Receivers get the first-deal badge too
        assertThat(badge(first, "FIRST_DEAL").path("earned").asBoolean()).isTrue();
        assertThat(badge(first, "GENEROUS_GIVER").path("earned").asBoolean()).isFalse();
    }

    @Test
    void sameTwoFriendsCannotFarmTheGiverBadge() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser friend = registerVerifiedUser("Friend");
        for (int i = 0; i < 3; i++) {
            giveAway(giver, friend, true);
        }
        JsonNode generous = badge(giver, "GENEROUS_GIVER");
        assertThat(generous.path("progress").asInt()).isEqualTo(3);
        assertThat(generous.path("earned").asBoolean()).isFalse();
        mockMvc.perform(get("/api/users/{id}/badges", 999_999_999L)).andExpect(status().isNotFound());
    }
}
