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

    // Recreate a pending pre-V33 checkout without exposing a legacy switch to API callers.
    private JsonNode legacyPayment(TestUser user, long requestId) throws Exception {
        jdbcTemplate.update("""
                INSERT INTO payments(exchange_request_id,payer_id,payee_id,amount,provider,txn_ref,expires_at)
                SELECT x.id,x.requester_id,i.user_id,i.price,'MOCK',UUID(),NOW()+INTERVAL 15 MINUTE
                FROM exchange_requests x JOIN items i ON x.item_id=i.id
                WHERE x.id=? AND NOT EXISTS (SELECT 1 FROM payments WHERE exchange_request_id=x.id AND status IN ('PENDING','PAID'))
                """,requestId);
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

        JsonNode payment = legacyPayment(deal.buyer(), deal.requestId());
        String ref = payment.path("txnRef").asString();
        assertThat(payment.path("status").asString()).isEqualTo("PENDING");
        assertThat(payment.path("amount").decimalValue()).isEqualByComparingTo("300000");
        assertThat(payment.path("checkoutUrl").asString()).isEqualTo("/payments/" + ref);
        // Pressing "pay" again resumes the same attempt instead of creating a second charge
        assertThat(legacyPayment(deal.buyer(), deal.requestId()).path("txnRef").asString()).isEqualTo(ref);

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
        String ref = legacyPayment(deal.buyer(), deal.requestId()).path("txnRef").asString();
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
        String ref = legacyPayment(deal.buyer(), deal.requestId()).path("txnRef").asString();
        bankSays(deal.buyer(), ref, true, 200);

        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/cancel", deal.requestId())))
                .andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("REFUNDED"));
    }

    @Test
    void failedOrAbandonedPaymentsCanBeRetried() throws Exception {
        Deal deal = acceptedDeal("SALE", 50000);
        String failed = legacyPayment(deal.buyer(), deal.requestId()).path("txnRef").asString();
        bankSays(deal.buyer(), failed, false, 200);

        String abandoned = legacyPayment(deal.buyer(), deal.requestId()).path("txnRef").asString();
        assertThat(abandoned).isNotEqualTo(failed);
        jdbcTemplate.update("update payments set expires_at = date_sub(now(), interval 1 minute) where txn_ref = ?", abandoned);
        bankSays(deal.buyer(), abandoned, true, 409);
        assertThat(paymentService.expireAbandoned(Instant.now())).isGreaterThanOrEqualTo(0);

        String retry = legacyPayment(deal.buyer(), deal.requestId()).path("txnRef").asString();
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
        String ref = legacyPayment(sale.buyer(), sale.requestId()).path("txnRef").asString();
        mockMvc.perform(as(stranger, get("/api/payments/{ref}", ref))).andExpect(status().isNotFound());

        // Nothing paid online yet for the gift deal
        mockMvc.perform(as(gift.seller(), get("/api/exchange-requests/{id}/payment", gift.requestId())))
                .andExpect(status().isNoContent());
    }

    @Autowired private com.campusflow.payment.service.EscrowService escrow;
    @Autowired private com.campusflow.wallet.WalletQueries wallets;

    private String begin(Deal d) throws Exception {
        return read(mockMvc.perform(as(d.buyer(),post("/api/exchange-requests/{id}/payment",d.requestId()))).andExpect(status().isOk()).andExpect(jsonPath("$.escrow.state").value("CREATED")))
                .path("txnRef").asString();
    }

    private TestUser admin() throws Exception {
        return withRole(registerVerifiedUser("Cashier"),"ROLE_ADMIN");
    }

    private void report(Deal d,String ref) throws Exception {
        mockMvc.perform(as(d.buyer(),post("/api/payments/{ref}/report",ref))).andExpect(status().isNoContent());
    }

    private void check(TestUser admin,String ref,int result) throws Exception {
        mockMvc.perform(as(admin,withJson(post("/api/admin/finance/escrows/"+ref),
                Map.of("received",true,"reference","SIM-"+ref)))).andExpect(status().is(result));
    }

    private void verifyHandover(Deal d) throws Exception {
        String code=read(mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/handover-code",d.requestId())))
                .andExpect(status().isOk())).path("code").asString();
        mockMvc.perform(as(d.buyer(),withJson(post("/api/exchange-requests/{id}/confirm-handover",d.requestId()),
                Map.of("code",code)))).andExpect(status().isOk());
    }

    private void age(Deal d,int hours) {
        jdbcTemplate.update("UPDATE exchange_requests SET completed_at=NOW()-INTERVAL ? HOUR WHERE id=?",hours,d.requestId());
        jdbcTemplate.update("""
            UPDATE sim_escrows SET release_at=NOW()+INTERVAL 72 HOUR-INTERVAL ? HOUR
            WHERE payment_id=(SELECT id FROM payments WHERE exchange_request_id=?)
            """,hours,d.requestId());
    }

    @Test
    void simulatedEscrowRequiresAdminAndBuyerAndWaitsFullWindow() throws Exception {
        Deal d=acceptedDeal("SALE",1500000);
        String ref=begin(d);
        assertThat(begin(d)).isEqualTo(ref);
        TestUser admin=admin();
        mockMvc.perform(as(d.buyer(),get("/api/payments/{ref}/qr",ref))).andExpect(status().isOk());
        mockMvc.perform(as(d.seller(),post("/api/payments/{ref}/report",ref))).andExpect(status().isForbidden());
        bankSays(d.buyer(),ref,true,409);
        report(d,ref);
        check(d.buyer(),ref,403);
        mockMvc.perform(as(admin,get("/api/admin/finance/escrows"))).andExpect(status().isOk());
        mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/complete",d.requestId()))).andExpect(status().isConflict());
        check(admin,ref,204);
        check(admin,ref,409);
        mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/complete",d.requestId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        assertThat(wallets.member(d.buyer().id(),0).buying()).isEqualTo(1500000);
        verifyHandover(d);
        assertThat(wallets.member(d.seller().id(),0).selling()).isEqualTo(1500000);
        var expected=Instant.now().plus(java.time.Duration.ofHours(72));
        var release=paymentService.get(d.buyer().id(),ref).escrow().releaseAt();
        assertThat(release).isBetween(expected.minusSeconds(60),expected.plusSeconds(2));
        age(d,71);
        escrow.advance(ref);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isZero();
        age(d,72);
        assertThat(escrow.due()).contains(ref);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> escrow.advance(ref));
            var b=pool.submit(() -> escrow.advance(ref));
            a.get(); b.get();
        }
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(1500000);
        assertThat(wallets.member(d.seller().id(),0).events()).hasSize(1);
        assertThat(wallets.admin(admin.id(),null,null,0).summary().discrepancies()).isZero();
    }

    @Test
    void disputeFreezesEscrowPastDeadline() throws Exception {
        Deal d=acceptedDeal("SALE",600000);
        String ref=begin(d);
        report(d,ref);
        check(admin(),ref,204);
        verifyHandover(d);
        mockMvc.perform(as(d.buyer(),withJson(post("/api/exchange-requests/{id}/dispute",d.requestId()),
                Map.of("reason","OTHER","description","Sản phẩm không như đã hẹn")))).andExpect(status().isCreated());
        age(d,73);
        escrow.advance(ref);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isZero();
        assertThat(wallets.member(d.buyer().id(),0).frozen()).isEqualTo(600000);
    }

    @Test
    void reportedTransfersSurviveTimeoutAndRefundOnlyAfterReconciliation() throws Exception {
        Deal d=acceptedDeal("SALE",250000);
        String ref=begin(d);
        report(d,ref);
        jdbcTemplate.update("UPDATE payments SET expires_at=NOW()-INTERVAL 2 HOUR WHERE txn_ref=?",ref);
        paymentService.expireAbandoned(Instant.now());
        assertThat(read(mockMvc.perform(as(d.buyer(),post("/api/exchange-requests/{id}/payment",d.requestId())))).path("txnRef").asString()).isEqualTo(ref);
        mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/cancel",d.requestId()))).andExpect(status().isOk());
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isZero();
        check(admin(),ref,204);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(250000);
    }

    @Test
    void lateSellerReportNeverAutomaticallyPaysAndSellerCanAgreeToRefund() throws Exception {
        Deal d=acceptedDeal("SALE",320000);
        String ref=begin(d);
        report(d,ref);
        check(admin(),ref,204);
        mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/complete",d.requestId()))).andExpect(status().isOk());
        jdbcTemplate.update("""
            UPDATE sim_escrows SET delivered_at=NOW()-INTERVAL 25 HOUR WHERE payment_id=(SELECT id FROM payments WHERE txn_ref=?)
            """,ref);
        escrow.advance(ref);
        escrow.advance(ref);
        assertThat(jdbcTemplate.queryForObject("""
            SELECT COUNT(*) FROM sim_escrow_events WHERE payment_id=(SELECT id FROM payments WHERE txn_ref=?) AND action='REMINDER'
            """,Long.class,ref)).isOne();
        jdbcTemplate.update("""
            UPDATE sim_escrows SET delivered_at=NOW()-INTERVAL 73 HOUR WHERE payment_id=(SELECT id FROM payments WHERE txn_ref=?)
            """,ref);
        escrow.advance(ref);
        assertThat(wallets.member(d.seller().id(),0).frozen()).isEqualTo(320000);
        mockMvc.perform(as(d.buyer(),post("/api/exchange-requests/{id}/cancel",d.requestId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/cancel",d.requestId()))).andExpect(status().isOk());
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(320000);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isZero();
    }

    @Test
    void newCheckoutsCannotBypassReviewOrReuseTransferCodes() throws Exception {
        Deal first=acceptedDeal("SALE",450000);
        Deal second=acceptedDeal("SALE",120000);
        TestUser cashier=admin();
        String ref=begin(first);
        mockMvc.perform(as(first.buyer(),post("/api/payments/{ref}/report",ref).param("receipt","-1")))
                .andExpect(status().isBadRequest());
        report(first,ref);
        mockMvc.perform(as(first.buyer(),post("/api/payments/{ref}/report",ref))).andExpect(status().isConflict());
        mockMvc.perform(as(cashier,withJson(post("/api/admin/finance/escrows/"+ref),
                Map.of("received",false,"note","Không có khoản thu")))).andExpect(status().isNoContent());
        assertThat(wallets.member(first.buyer().id(),0).balance().available()).isZero();
        String retry=begin(first);
        assertThat(retry).isNotEqualTo(ref);
        report(first,retry);
        check(cashier,retry,204);
        String other=begin(second);
        report(second,other);
        mockMvc.perform(as(cashier,withJson(post("/api/admin/finance/escrows/"+other),
                Map.of("received",true,"reference","SIM-"+retry)))).andExpect(status().isConflict());
        assertThat(paymentService.get(second.buyer().id(),other).escrow().state()).isEqualTo("REPORTED");
        mockMvc.perform(as(first.seller(),post("/api/exchange-requests/{id}/cancel",first.requestId())))
                .andExpect(status().isOk());
        assertThat(wallets.member(first.buyer().id(),0).balance().available()).isEqualTo(450000);
        assertThat(wallets.member(first.seller().id(),0).balance().available()).isZero();
    }

    @Test
    void expiredAndCashAttemptsDoNotProduceWalletCredits() throws Exception {
        Deal d=acceptedDeal("SALE",410000);
        String ref=begin(d);
        jdbcTemplate.update("UPDATE payments SET expires_at=NOW()-INTERVAL 1 DAY WHERE txn_ref=?",ref);
        mockMvc.perform(as(d.buyer(),post("/api/payments/{ref}/report",ref))).andExpect(status().isConflict());
        String next=begin(d);
        assertThat(next).isNotEqualTo(ref);
        mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/complete",d.requestId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(paymentService.get(d.buyer().id(),next).status().name()).isEqualTo("EXPIRED");
        assertThat(wallets.member(d.seller().id(),0).events()).isEmpty();
    }
}
