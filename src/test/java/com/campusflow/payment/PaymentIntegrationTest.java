package com.campusflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.payment.service.PaymentService;
import com.campusflow.support.IntegrationTest;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Escrow-style online payment with the simulated gateway. */
class PaymentIntegrationTest extends IntegrationTest {

    @Autowired
    private PaymentService paymentService;

    private record Deal(TestUser seller, TestUser buyer, long itemId, long requestId) {
    }

    private Deal acceptedDeal(String itemType, Integer price) throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        Map<String, Object> body = price == null
                ? Map.of("categoryId", 2, "title", "Tai nghe", "description", "Tốt", "itemType", itemType, "condition", "USED")
                : Map.of("categoryId", 2, "title", "Tai nghe", "description", "Tốt", "itemType", itemType,
                        "price", price, "condition", "USED");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), body)))
                .andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        return new Deal(seller, buyer, itemId, requestId);
    }

    private JsonNode pay(TestUser user, long requestId) throws Exception {
        return read(mockMvc.perform(as(user, post("/api/exchange-requests/{id}/payment", requestId)))
                .andExpect(status().isOk()));
    }

    private void bankSays(TestUser user, String txnRef, boolean success, int expectedStatus) throws Exception {
        mockMvc.perform(as(user, withJson(post("/api/payments/{ref}/mock-result", txnRef), Map.of("success", success))))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void paymentIsHeldUntilTheHandOverThenReleasedToTheSeller() throws Exception {
        Deal deal = acceptedDeal("SALE", 300000);

        JsonNode payment = pay(deal.buyer(), deal.requestId());
        String ref = payment.path("txnRef").asString();
        assertThat(payment.path("status").asString()).isEqualTo("PENDING");
        assertThat(payment.path("amount").decimalValue()).isEqualByComparingTo("300000");
        assertThat(payment.path("checkoutUrl").asString()).isEqualTo("/payments/" + ref);
        // Pressing "pay" again resumes the same attempt instead of creating a second charge
        assertThat(pay(deal.buyer(), deal.requestId()).path("txnRef").asString()).isEqualTo(ref);

        // Only the buyer can pay, and the seller never sees the checkout link
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/payment", deal.requestId())))
                .andExpect(status().isForbidden());
        bankSays(deal.seller(), ref, true, 403);
        mockMvc.perform(as(deal.seller(), get("/api/exchange-requests/{id}/payment", deal.requestId())))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.checkoutUrl").doesNotExist());

        bankSays(deal.buyer(), ref, true, 200);
        bankSays(deal.buyer(), ref, true, 409);
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/payment", deal.requestId())))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.seller(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.payer").value(false));

        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/complete", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handoverVerified").value(false));
        mockMvc.perform(as(deal.buyer(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("SETTLED"));
        assertSettledProgress(deal.buyer(), 0);
        assertSettledProgress(deal.seller(), 0);
    }

    @Test
    void confirmedHandoverStillCountsForBothParticipants() throws Exception {
        Deal deal = acceptedDeal("SALE", 300000);
        String ref = pay(deal.buyer(), deal.requestId()).path("txnRef").asString();
        bankSays(deal.buyer(), ref, true, 200);
        assertSettledProgress(deal.buyer(), 0);
        String code = read(mockMvc.perform(as(deal.seller(),
                post("/api/exchange-requests/{id}/handover-code", deal.requestId())))
                .andExpect(status().isOk())).path("code").asString();
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/confirm-handover", deal.requestId()),
                Map.of("code", code)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.handoverVerified").value(true));
        mockMvc.perform(as(deal.buyer(), get("/api/users/me/payments")))
                .andExpect(jsonPath("$.content[0].status").value("SETTLED"))
                .andExpect(jsonPath("$.content[0].payer").value(true));
        assertSettledProgress(deal.buyer(), 1);
        assertSettledProgress(deal.seller(), 1);
    }

    private void assertSettledProgress(TestUser user, int count) throws Exception {
        JsonNode badges = read(mockMvc.perform(as(user, get("/api/users/me/badges"))).andExpect(status().isOk()));
        for (JsonNode badge : badges) {
            if ("SAFE_TRADE".equals(badge.path("code").asString())) {
                assertThat(badge.path("progress").asInt(-1)).isEqualTo(count);
                return;
            }
        }
        throw new AssertionError("Missing SAFE_TRADE badge");
    }

    @Test
    void cancellingAPaidDealRefundsTheBuyer() throws Exception {
        Deal deal = acceptedDeal("SALE", 120000);
        String ref = pay(deal.buyer(), deal.requestId()).path("txnRef").asString();
        bankSays(deal.buyer(), ref, true, 200);

        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/cancel", deal.requestId())))
                .andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("REFUNDED"));
    }

    @Test
    void failedOrAbandonedPaymentsCanBeRetried() throws Exception {
        Deal deal = acceptedDeal("SALE", 50000);
        String failed = pay(deal.buyer(), deal.requestId()).path("txnRef").asString();
        bankSays(deal.buyer(), failed, false, 200);

        String abandoned = pay(deal.buyer(), deal.requestId()).path("txnRef").asString();
        assertThat(abandoned).isNotEqualTo(failed);
        jdbcTemplate.update("update payments set expires_at = date_sub(now(), interval 1 minute) where txn_ref = ?", abandoned);
        bankSays(deal.buyer(), abandoned, true, 409);
        assertThat(paymentService.expireAbandoned(Instant.now())).isGreaterThanOrEqualTo(0);

        String retry = pay(deal.buyer(), deal.requestId()).path("txnRef").asString();
        bankSays(deal.buyer(), retry, true, 200);
    }

    @Test
    void onlyAcceptedPaidListingsCanBePaidAndOutsidersSeeNothing() throws Exception {
        Deal gift = acceptedDeal("GIVEAWAY", null);
        mockMvc.perform(as(gift.buyer(), post("/api/exchange-requests/{id}/payment", gift.requestId())))
                .andExpect(status().isBadRequest());

        Deal sale = acceptedDeal("SALE", 80000);
        TestUser stranger = registerVerifiedUser("Stranger");
        mockMvc.perform(as(stranger, post("/api/exchange-requests/{id}/payment", sale.requestId())))
                .andExpect(status().isNotFound());
        String ref = pay(sale.buyer(), sale.requestId()).path("txnRef").asString();
        mockMvc.perform(as(stranger, get("/api/payments/{ref}", ref))).andExpect(status().isNotFound());

        // Nothing paid online yet for the gift deal
        mockMvc.perform(as(gift.seller(), get("/api/exchange-requests/{id}/payment", gift.requestId())))
                .andExpect(status().isNoContent());
    }
}
