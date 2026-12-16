package com.campusflow.exchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

/**
 * On receipt the buyer either accepts the item (the money goes to the seller) or returns it at their
 * own cost (the seller confirms it came back and the buyer is refunded). No complaints after accepting.
 */
class ReturnFlowIntegrationTest extends IntegrationTest {

    @Autowired
    private ExchangeService exchangeService;

    private record Deal(TestUser seller, TestUser buyer, long requestId) {
    }

    /** A meetup deal paid online (the payment is inserted: how it was paid does not matter here). */
    private Deal paidMeetupDeal() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Bàn phím cơ", "description", "Còn tốt, đủ phím",
                        "itemType", "SALE", "price", 400_000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        jdbcTemplate.update("""
                INSERT INTO payments (exchange_request_id, payer_id, payee_id, amount, provider, status, txn_ref, expires_at, paid_at)
                VALUES (?, ?, ?, 400000, 'MOCK', 'PAID', ?, NOW() + INTERVAL 1 HOUR, NOW())""",
                requestId, buyer.id(), seller.id(), "RET" + requestId);
        jdbcTemplate.update("UPDATE exchange_requests SET paid_at = NOW() WHERE id = ?", requestId);
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isOk());
        return new Deal(seller, buyer, requestId);
    }

    private String paymentStatus(Deal deal) {
        return jdbcTemplate.queryForObject("select status from payments where exchange_request_id = ?", String.class,
                deal.requestId());
    }

    private void addEvidence(TestUser user, long requestId, int seed) throws Exception {
        byte[] content = new byte[512];
        content[3] = 0x20;
        System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, content, 4, 8);
        content[100] = (byte) seed;
        mockMvc.perform(multipart("/api/exchange-requests/{id}/evidence", requestId)
                        .file(new MockMultipartFile("file", "clip.mp4", "video/mp4", content))
                        .header("Authorization", "Bearer " + user.accessToken()))
                .andExpect(status().isCreated());
    }

    @Test
    void acceptingPaysTheSellerAndComplaintsAreNoLongerOpened() throws Exception {
        Deal deal = paidMeetupDeal();
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/received", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(paymentStatus(deal)).isEqualTo("SETTLED");

        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/dispute", deal.requestId()),
                        Map.of("reason", "COUNTERFEIT", "description", "Phím bị liệt sau 2 ngày dùng"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/return", deal.requestId()),
                Map.of("reason", "NOT_WORKING")))).andExpect(status().isConflict());
    }

    @Test
    void returnedItemConfirmedBySellerRefundsTheBuyerWithoutStrikes() throws Exception {
        Deal deal = paidMeetupDeal();
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/return", deal.requestId()),
                        Map.of("reason", "CHANGED_MIND", "note", "Mình mua nhầm layout"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemReturn.reason").value("CHANGED_MIND"))
                .andExpect(jsonPath("$.itemReturn.reasonLabel").value("Đổi ý"));
        // A return in progress cannot be turned into a cancellation, by either side
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/cancel", deal.requestId())))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/cancel", deal.requestId())))
                .andExpect(status().isConflict());
        // Only the seller confirms getting it back
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/return/received", deal.requestId())))
                .andExpect(status().isForbidden());

        // Handed back at a meetup: no waybill needed
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/return/sent", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemReturn.sentAt").isNotEmpty());
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/return/received", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(paymentStatus(deal)).isEqualTo("REFUNDED");
        assertThat(jdbcTemplate.queryForObject("select count(*) from deal_strikes where user_id in (?, ?)", Integer.class,
                deal.buyer().id(), deal.seller().id())).isZero();

        // The next seller sees how many items this buyer returned (shown, never blocking)
        mockMvc.perform(as(deal.buyer(), get("/api/users/me/trust")))
                .andExpect(jsonPath("$.recentReturns").value(1))
                .andExpect(jsonPath("$.returns").value(1));
    }

    @Test
    void aSilentSellerIsTreatedAsHavingTheItemBack() throws Exception {
        Deal deal = paidMeetupDeal();
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/return", deal.requestId()),
                Map.of("reason", "DAMAGED")))).andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/return/sent", deal.requestId())))
                .andExpect(status().isOk());
        // It does not complete as "accepted" in the meantime
        assertThat(exchangeService.completeUnanswered(Instant.now().plus(Duration.ofDays(30)))).isZero();

        jdbcTemplate.update("UPDATE exchange_requests SET return_sent_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(8))), deal.requestId());
        exchangeService.refundUnconfirmedReturns(Instant.now());
        assertThat(paymentStatus(deal)).isEqualTo("REFUNDED");
    }

    @Test
    void aReturnTheSellerDisputesWaitsForStaffWhoCompareBothSidesEvidence() throws Exception {
        Deal deal = paidMeetupDeal();
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/return", deal.requestId()),
                Map.of("reason", "NOT_AS_DESCRIBED")))).andExpect(status().isOk());
        addEvidence(deal.buyer(), deal.requestId(), 1);
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/return/sent", deal.requestId())))
                .andExpect(status().isOk());

        // Return disputes have their own staff queue, not the support inbox
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/problems", deal.requestId()),
                        Map.of("reason", "RETURN_MISMATCH", "message", "Hàng trả về bị gãy 2 phím"))))
                .andExpect(status().isBadRequest());
        // The seller must show how the item came back before disputing it
        Map<String, String> mismatch = Map.of("note", "Hàng trả về bị gãy 2 phím, lúc giao còn nguyên");
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/return/dispute", deal.requestId()), mismatch)))
                .andExpect(status().isBadRequest());
        addEvidence(deal.seller(), deal.requestId(), 2);
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/return/dispute", deal.requestId()), mismatch)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemReturn.disputeNote").value("Hàng trả về bị gãy 2 phím, lúc giao còn nguyên"));
        // Only the seller can dispute a return
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/return/dispute", deal.requestId()), mismatch)))
                .andExpect(status().isForbidden());

        // No automatic refund while staff look at it
        jdbcTemplate.update("UPDATE exchange_requests SET return_sent_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(8))), deal.requestId());
        exchangeService.refundUnconfirmedReturns(Instant.now());
        assertThat(paymentStatus(deal)).isEqualTo("PAID");

        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        // It waits in the returns queue, with no support ticket; the money is not in the payout queue
        mockMvc.perform(as(admin, get("/api/moderation/returns")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.dealId == %d)].itemReturn.reasonLabel".formatted(deal.requestId()))
                        .value("Không đúng mô tả"));
        mockMvc.perform(as(admin, get("/api/moderation/inbox")))
                .andExpect(jsonPath("$.openReturnDisputes").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        assertThat(jdbcTemplate.queryForObject("select count(*) from support_tickets where related_exchange_id = ?",
                Long.class, deal.requestId())).isZero();
        mockMvc.perform(as(admin, post("/api/moderation/ai/cases/digest")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.returnsDisputedBySeller[?(@.dealId == %d)].buyerEvidence".formatted(deal.requestId()))
                        .value(1));
        // Staff compare both sides' photos next to the return details; students cannot use this endpoint.
        mockMvc.perform(as(admin, get("/api/moderation/exchanges/{id}/evidence", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.party == 'BUYER')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.party == 'SELLER')]").isNotEmpty());
        mockMvc.perform(as(admin, get("/api/moderation/exchanges/{id}", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemReturn.disputedAt").isNotEmpty());
        mockMvc.perform(as(deal.buyer(), get("/api/moderation/exchanges/{id}/evidence", deal.requestId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(admin, withJson(post("/api/moderation/exchanges/{id}/decision", deal.requestId()),
                        Map.of("outcome", "RELEASE_TO_SELLER", "reason", "Video người bán cho thấy phím gãy khi mở hàng trả về",
                                "closeTickets", true))))
                .andExpect(status().isOk());
        assertThat(paymentStatus(deal)).isEqualTo("SETTLED");
    }

    @Test
    void staffKeepInternalNotesThatTheUserNeverSees() throws Exception {
        TestUser buyer = registerVerifiedUser("Buyer");
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        Integer notificationsBefore = jdbcTemplate.queryForObject("select count(*) from notifications where recipient_id = ?",
                Integer.class, buyer.id());
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/users/{id}/notes", buyer.id()),
                        Map.of("content", "Trả 4 món trong tháng, đã nhắn nhắc nhở"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authorId").value(moderator.id()));
        mockMvc.perform(as(moderator, get("/api/moderation/users/{id}/notes", buyer.id())))
                .andExpect(jsonPath("$[0].content").value("Trả 4 món trong tháng, đã nhắn nhắc nhở"));
        mockMvc.perform(as(buyer, get("/api/moderation/users/{id}/notes", buyer.id()))).andExpect(status().isForbidden());
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/users/{id}/notes", moderator.id()),
                Map.of("content", "Tự ghi về mình")))).andExpect(status().isForbidden());
        assertThat(jdbcTemplate.queryForObject("select count(*) from notifications where recipient_id = ?", Integer.class,
                buyer.id())).isEqualTo(notificationsBefore);
    }
}
