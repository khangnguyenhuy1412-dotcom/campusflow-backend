package com.campusflow.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.support.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class BadgesIntegrationTest extends IntegrationTest {

    @Autowired
    private ExchangeService exchangeService;

    private long giveAway(TestUser giver, TestUser receiver, boolean confirmedByReceiver) throws Exception {
        long itemId = read(mockMvc.perform(as(giver, withJson(post("/api/items"), Map.of(
                        "categoryId", 1, "title", "Sách cũ tặng lại", "description", "Miễn phí",
                        "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isOk());
        if (confirmedByReceiver) {
            mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/received", requestId))).andExpect(status().isOk());
        } else {
            // The receiver never answers: the deal completes by itself once the confirmation window is over
            exchangeService.completeUnanswered(Instant.now().plus(Duration.ofDays(4)));
            mockMvc.perform(as(giver, get("/api/exchange-requests/{id}", requestId)))
                    .andExpect(jsonPath("$.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.receiverConfirmed").value(false));
        }
        return requestId;
    }

    private JsonNode badge(TestUser user, String code) throws Exception {
        JsonNode badges = read(mockMvc.perform(as(user, get("/api/users/me/badges"))).andExpect(status().isOk()));
        for (JsonNode badge : badges) {
            if (badge.path("code").asString().equals(code)) {
                return badge;
            }
        }
        throw new AssertionError("No badge " + code);
    }

    @Test
    void generousGiverNeedsThreeReceiverConfirmedGiftsToDifferentPeople() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser first = registerVerifiedUser("First");
        TestUser second = registerVerifiedUser("Second");

        assertThat(badge(giver, "FIRST_DEAL").path("earned").asBoolean()).isFalse();

        giveAway(giver, first, true);
        giveAway(giver, first, true);
        // A deal that completed automatically (the receiver never confirmed) does not count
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

    @Test
    void onlyVerifiedFeedbackFromThreePeopleUnlocksTrust() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser a = registerVerifiedUser("First");
        TestUser b = registerVerifiedUser("Second");
        TestUser c = registerVerifiedUser("Third");
        for (TestUser reviewer : new TestUser[]{a, b, a}) {
            review(reviewer, giveAway(owner, reviewer, true));
        }
        giveAway(owner, c, true);
        long verified = giveAway(owner, c, true);
        review(c, giveAway(owner, c, false));
        assertThat(badge(owner, "TRUSTED_TRADER").path("earned").asBoolean()).isFalse();
        JsonNode criteria = badge(owner, "TRUSTED_TRADER").path("conditions");
        assertThat(criteria.get(0).path("value").asInt()).isEqualTo(5);
        assertThat(criteria.get(2).path("value").asInt()).isEqualTo(2);
        assertThat(badge(owner, "STUDY_SUPPORTER").path("earned").asBoolean()).isTrue();
        assertThat(badge(owner, "COMMUNITY_CONNECTOR").path("progress").asInt()).isEqualTo(3);
        review(c, verified);
        assertThat(badge(owner, "TRUSTED_MEMBER").path("progress").asInt()).isEqualTo(4);
        assertThat(badge(owner, "TRUSTED_TRADER").path("earned").asBoolean()).isTrue();
        JsonNode profile = read(mockMvc.perform(get("/api/users/{id}", owner.id())));
        assertThat(profile.path("verifiedDeals").asInt()).isEqualTo(5);
        assertThat(profile.path("giftsGiven").asInt()).isEqualTo(5);
        assertThat(profile.path("reviewCount").asInt()).isEqualTo(5);
        mockMvc.perform(as(owner, withJson(put("/api/users/me/badges/pins"),
                Map.of("codes", List.of("TRUSTED_TRADER", "FIRST_DEAL", "GREEN_SEED"))))).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE reviews SET hidden = true WHERE exchange_request_id = ?", verified);
        assertThat(badge(owner, "TRUSTED_TRADER").path("earned").asBoolean()).isFalse();
        assertThat(badge(owner, "TRUSTED_TRADER").path("pinOrder").asInt(0)).isZero();
        for (JsonNode earned : read(mockMvc.perform(get("/api/users/{id}/badges", owner.id())))) {
            assertThat(earned.path("code").asString()).isNotEqualTo("TRUSTED_TRADER");
        }
    }

    @Test
    void pinsArePrivateToEditAndPublicToViewOnlyWhileEarned() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser other = registerVerifiedUser("Other");
        String path = "/api/users/me/badges/pins";
        String publicPath = "/api/users/{id}/badges";
        mockMvc.perform(get("/api/users/me/badges")).andExpect(status().isUnauthorized());
        mockMvc.perform(withJson(put(path), Map.of("codes", List.of()))).andExpect(status().isUnauthorized());
        assertThat(read(mockMvc.perform(get(publicPath, owner.id()))).size()).isZero();
        giveAway(owner, other, true);
        var selection = Map.of("codes", List.of("GREEN_SEED", "FIRST_DEAL"));
        mockMvc.perform(as(owner, withJson(put(path), selection))).andExpect(status().isOk());
        mockMvc.perform(as(other, withJson(put(path), selection))).andExpect(status().isBadRequest());
        for (var codes : List.of(List.of("UNKNOWN"), List.of("FIRST_DEAL", "FIRST_DEAL"),
                List.of("ECO_HERO"), List.of("FIRST_DEAL", "GREEN_SEED", "TRUSTED_TRADER", "ECO_HERO"))) {
            mockMvc.perform(as(owner, withJson(put(path), Map.of("codes", codes)))).andExpect(status().isBadRequest());
        }
        JsonNode shown = read(mockMvc.perform(get(publicPath, owner.id())).andExpect(status().isOk()));
        assertThat(shown.size()).isEqualTo(2);
        for (JsonNode badge : shown) {
            assertThat(badge.path("earned").asBoolean()).isTrue();
            assertThat(badge.path("conditions").size()).isZero();
            assertThat(badge.path("pinOrder").asInt()).isEqualTo(badge.path("code").asString().equals("GREEN_SEED") ? 1 : 2);
        }
        assertThat(badge(owner, "GREEN_SEED").path("pinOrder").asInt()).isOne();
        mockMvc.perform(as(owner, withJson(put(path), Map.of("codes", List.of())))).andExpect(status().isOk());
        assertThat(badge(owner, "GREEN_SEED").path("pinOrder").asInt(0)).isZero();
    }

    private void review(TestUser reviewer, long requestId) throws Exception {
        mockMvc.perform(as(reviewer, withJson(post("/api/exchange-requests/{id}/reviews", requestId),
                Map.of("rating", 5, "comment", "Rất nhiệt tình")))).andExpect(status().isCreated());
    }

    @Test
    void bothStudentsHandOnAnItemInABarter() throws Exception {
        TestUser giver = registerVerifiedUser("Owner");
        TestUser receiver = registerVerifiedUser("Requester");
        long first = barterItem(giver);
        long second = barterItem(receiver);
        long id = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"),
                Map.of("itemId", first, "offeredItemId", second)))).andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", id))).andExpect(status().isOk());
        String code = read(mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/handover-code", id))))
                .path("code").asString();
        mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests/{id}/confirm-handover", id),
                Map.of("code", code)))).andExpect(status().isOk());
        for (TestUser student : new TestUser[]{giver, receiver}) {
            assertThat(badge(student, "ECO_HERO").path("progress").asInt()).isEqualTo(1);
            assertThat(badge(student, "GENEROUS_GIVER").path("progress").asInt()).isZero();
        }
    }

    private long barterItem(TestUser owner) throws Exception {
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), Map.of(
                "categoryId", 1, "title", "Trao đổi giáo trình", "description", "Sách đã qua sử dụng",
                "exchangePreference", "Giáo trình", "itemType", "EXCHANGE", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void refundedDisputedAndScamDealsDoNotCountForBadges() throws Exception {
        TestUser owner = registerVerifiedUser("BadgeOwner");
        TestUser buyer = registerVerifiedUser("BadgeBuyer");

        long deal1 = giveAway(owner, buyer, true);
        review(buyer, deal1);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isTrue();
        assertThat(badge(owner, "TRUSTED_MEMBER").path("progress").asInt()).isEqualTo(1);

        // Open dispute excludes both deal and review from badge eligibility.
        jdbcTemplate.update("INSERT INTO disputes(exchange_request_id, reason, description, status) VALUES (?, 'DAMAGED', 'Hàng lỗi', 'OPEN')", deal1);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isFalse();
        assertThat(badge(owner, "TRUSTED_MEMBER").path("progress").asInt()).isZero();

        // Resolving for seller restores eligibility; resolving for buyer removes it again.
        jdbcTemplate.update("UPDATE disputes SET status = 'RESOLVED_FOR_SELLER' WHERE exchange_request_id = ?", deal1);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isTrue();
        jdbcTemplate.update("UPDATE disputes SET status = 'RESOLVED_FOR_BUYER' WHERE exchange_request_id = ?", deal1);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isFalse();

        // A refunded payment excludes the deal from badges.
        long deal2 = giveAway(owner, buyer, true);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isTrue();
        jdbcTemplate.update("""
                INSERT INTO payments(exchange_request_id, payer_id, payee_id, amount, provider, txn_ref, status, expires_at)
                VALUES (?, ?, ?, 100000, 'MOCK', ?, 'REFUNDED', NOW())
                """, deal2, buyer.id(), owner.id(), "REFUND-BADGE-" + deal2);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isFalse();

        // A resolved SCAM report removing the item also excludes the deal.
        long deal3 = giveAway(owner, buyer, true);
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isTrue();
        long item3 = jdbcTemplate.queryForObject("SELECT item_id FROM exchange_requests WHERE id = ?", Long.class, deal3);
        jdbcTemplate.update("""
                INSERT INTO reports(reporter_id, target_type, target_item_id, target_user_id, reason, status, action)
                VALUES (?, 'ITEM', ?, ?, 'SCAM', 'RESOLVED', 'REMOVE_ITEM')
                """, buyer.id(), item3, owner.id());
        assertThat(badge(owner, "FIRST_DEAL").path("earned").asBoolean()).isFalse();
        assertThat(read(mockMvc.perform(get("/api/users/{id}", owner.id()))).path("verifiedDeals").asInt()).isZero();
    }
}
