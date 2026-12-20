package com.campusflow.exchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Gifts can be posted (nothing to pay, the receiver pays the courier), swaps happen in person and need
 * no listed item, either side can open the chat about a request, and a payout whose deal still has an
 * open problem stays out of the admin's payout queue.
 */
class DealOptionsIntegrationTest extends IntegrationTest {

    private static final String ADDRESS = "Nguyễn Văn A, 0901234567, 227 Nguyễn Văn Cừ, Quận 5, TP.HCM";

    @Autowired
    private ExchangeService exchangeService;

    @Autowired
    private com.campusflow.wallet.WalletSettlement walletSettlement;

    private long createItem(TestUser owner, Map<String, Object> fields) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("categoryId", 2, "title", "Giáo trình Giải tích",
                "description", "Còn mới, ít ghi chú", "condition", "USED"));
        body.putAll(fields);
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), body))).andExpect(status().isCreated()))
                .path("id").asLong();
    }

    @Test
    void aGiftCanBePostedWithoutAnyPayment() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser receiver = registerVerifiedUser("Receiver");
        long itemId = createItem(giver, Map.of("itemType", "GIVEAWAY", "shippingAvailable", true));
        mockMvc.perform(get("/api/items/{id}", itemId)).andExpect(jsonPath("$.shippingAvailable").value(true));

        long requestId = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"),
                        Map.of("itemId", itemId, "deliveryMethod", "SHIPPING", "shippingAddress", ADDRESS))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payBy").doesNotExist());
        // No payment to wait for: the giver ships straight away
        mockMvc.perform(as(giver, withJson(post("/api/exchange-requests/{id}/shipped", requestId),
                        Map.of("carrier", "GHN", "trackingCode", "GHN123456"))))
                .andExpect(status().isOk());
        // A gift cannot be "returned for a refund"; the receiver accepts it (or reports a problem)
        mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests/{id}/return", requestId),
                Map.of("reason", "CHANGED_MIND")))).andExpect(status().isBadRequest());
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/received", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void anUnsentGiftIsCancelledAfterTheShipWindowFromAcceptance() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser receiver = registerVerifiedUser("Receiver");
        long itemId = createItem(giver, Map.of("itemType", "GIVEAWAY", "shippingAvailable", true));
        long requestId = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"),
                        Map.of("itemId", itemId, "deliveryMethod", "SHIPPING", "shippingAddress", ADDRESS))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE exchange_requests SET accepted_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(4))), requestId);
        exchangeService.cancelUnshipped(Instant.now());
        assertThat(jdbcTemplate.queryForObject("select status from exchange_requests where id = ?", String.class, requestId))
                .isEqualTo("CANCELLED");
    }

    @Test
    void swapsHappenInPersonAndNeedNoListedItem() throws Exception {
        TestUser owner = registerVerifiedUser("Owner");
        TestUser requester = registerVerifiedUser("Requester");
        long itemId = createItem(owner, Map.of("itemType", "EXCHANGE", "shippingAvailable", true,
                "exchangePreference", "Sách lập trình"));
        mockMvc.perform(get("/api/items/{id}", itemId)).andExpect(jsonPath("$.shippingAvailable").value(false));

        mockMvc.perform(as(requester, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(requester, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId,
                        "message", "Mình đổi cuốn Clean Code, gặp ở thư viện nhé", "deliveryMethod", "SHIPPING",
                        "shippingAddress", ADDRESS))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(requester, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId,
                        "message", "Mình đổi cuốn Clean Code, gặp ở thư viện nhé"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.offeredItem").doesNotExist());
    }

    @Test
    void theSellerCanWriteFirstToSomeoneWhoSentARequest() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        TestUser stranger = registerVerifiedUser("Stranger");
        long itemId = createItem(seller, Map.of("itemType", "SALE", "price", 50_000));
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();

        long conversationId = read(mockMvc.perform(as(seller, post("/api/conversations/for-request/{id}", requestId)))
                .andExpect(status().isOk())).path("id").asLong();
        mockMvc.perform(as(seller, withJson(post("/api/conversations/{id}/messages", conversationId),
                Map.of("content", "Chào bạn, chiều nay gặp ở cổng trường được không?")))).andExpect(status().isCreated());
        // The buyer lands in the same conversation; outsiders cannot open it
        mockMvc.perform(as(buyer, withJson(post("/api/conversations"), Map.of("itemId", itemId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(conversationId));
        mockMvc.perform(as(stranger, post("/api/conversations/for-request/{id}", requestId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void sellerMoneyWithAnOpenProblemStaysHeldUntilStaffCloseIt() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = createItem(seller, Map.of("itemType", "SALE", "price", 120_000));
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        long ticketId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests/{id}/problems", requestId),
                Map.of("reason", "BAD_FAITH", "message", "Món đồ khác hẳn ảnh, người bán không trả lời"))))
                .andExpect(status().isCreated())).path("id").asLong();
        jdbcTemplate.update("""
                INSERT INTO payments (exchange_request_id, payer_id, payee_id, amount, provider, status, txn_ref, expires_at, paid_at)
                VALUES (?, ?, ?, 120000, 'PAYOS', 'RELEASE_PENDING', ?, NOW() + INTERVAL 1 HOUR, NOW())""",
                requestId, buyer.id(), seller.id(), "HLD" + requestId);
        String status = "select status from payments where txn_ref = 'HLD" + requestId + "'";

        walletSettlement.settleWaiting();
        assertThat(jdbcTemplate.queryForObject(status, String.class)).isEqualTo("RELEASE_PENDING");
        mockMvc.perform(as(seller, get("/api/users/me/wallet"))).andExpect(jsonPath("$.balance.available").value(0));

        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        mockMvc.perform(as(admin, post("/api/moderation/support-tickets/{id}/close", ticketId))).andExpect(status().isOk());
        walletSettlement.settleWaiting();
        assertThat(jdbcTemplate.queryForObject(status, String.class)).isEqualTo("SETTLED");
        mockMvc.perform(as(seller, get("/api/users/me/wallet"))).andExpect(jsonPath("$.balance.available").value(120000));
    }
}
