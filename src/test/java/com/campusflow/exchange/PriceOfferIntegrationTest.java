package com.campusflow.exchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Structured haggling on SALE listings: offer, counter-offer, accept, and the agreed price is what gets paid. */
class PriceOfferIntegrationTest extends IntegrationTest {

    private long createItem(TestUser owner, String type, Integer price) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("categoryId", 2, "title", "Bàn học gỗ", "description", "Chắc chắn",
                "itemType", type, "condition", "USED"));
        if (price != null) {
            body.put("price", price);
        }
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), body)))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private long offer(TestUser buyer, long itemId, Integer price) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("itemId", itemId));
        if (price != null) {
            body.put("offerPrice", price);
        }
        return read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), body)))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private void counter(TestUser user, long requestId, int amount, int expectedStatus) throws Exception {
        mockMvc.perform(as(user, withJson(post("/api/exchange-requests/{id}/counter-offer", requestId), Map.of("amount", amount))))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void buyerAndSellerHaggleUntilTheBuyerAcceptsAndPaysTheAgreedPrice() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = createItem(seller, "SALE", 500000);
        long requestId = offer(buyer, itemId, 350000);

        mockMvc.perform(as(seller, get("/api/exchange-requests/{id}", requestId)))
                .andExpect(jsonPath("$.offerPrice").value(350000))
                .andExpect(jsonPath("$.offerBy").value("REQUESTER"));

        // Turns alternate: the buyer cannot outbid themselves before the seller answers
        counter(buyer, requestId, 360000, 409);
        counter(seller, requestId, 450000, 200);
        // After a counter-offer the seller waits for the buyer
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isConflict());
        counter(seller, requestId, 440000, 409);
        counter(buyer, requestId, 600000, 400);
        counter(buyer, requestId, 400000, 200);
        counter(seller, requestId, 420000, 200);

        mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/accept-offer", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.agreedPrice").value(420000));
        mockMvc.perform(as(seller, get("/api/items/{id}", itemId))).andExpect(jsonPath("$.status").value("IN_TRANSACTION"));

        JsonNode history = read(mockMvc.perform(as(buyer, get("/api/exchange-requests/{id}/offers", requestId))));
        assertThat(history).hasSize(4);
        assertThat(history.get(0).path("byOwner").asBoolean()).isFalse();
        assertThat(history.get(3).path("amount").decimalValue()).isEqualByComparingTo("420000");

        // The seller was told about the accepted price; the buyer about each counter-offer
        mockMvc.perform(as(seller, get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("EXCHANGE_ACCEPTED"));
        mockMvc.perform(as(buyer, get("/api/notifications")))
                .andExpect(jsonPath("$.content[?(@.type == 'PRICE_COUNTER_OFFER')]").isNotEmpty());

        JsonNode payment = read(mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/payment", requestId)))
                .andExpect(status().isOk()));
        assertThat(payment.path("amount").decimalValue()).isEqualByComparingTo("420000");
    }

    @Test
    void sellerAcceptsTheBuyersOfferDirectly() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long requestId = offer(buyer, createItem(seller, "SALE", 200000), 150000);

        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId)))
                .andExpect(jsonPath("$.agreedPrice").value(150000));
        // Nothing left to accept for the buyer
        mockMvc.perform(as(buyer, post("/api/exchange-requests/{id}/accept-offer", requestId))).andExpect(status().isConflict());
    }

    @Test
    void offersOnlyApplyToPricedListingsAndStayBelowThePrice() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long gift = createItem(seller, "GIVEAWAY", null);
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", gift, "offerPrice", 10000))))
                .andExpect(status().isBadRequest());

        long sale = createItem(seller, "SALE", 100000);
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", sale, "offerPrice", 100000))))
                .andExpect(status().isBadRequest());

        // A request without an offer is accepted at the listing price and cannot be countered by the seller
        long requestId = offer(buyer, sale, null);
        counter(seller, requestId, 120000, 409);
        TestUser stranger = registerVerifiedUser("Stranger");
        counter(stranger, requestId, 90000, 404);
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId)))
                .andExpect(jsonPath("$.agreedPrice").value(100000));
    }
}
