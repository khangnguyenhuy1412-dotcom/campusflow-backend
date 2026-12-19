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

    private static final String CASES="/api/moderation/escrow-cases";

    private String partyUrl(Deal d) {
        return "/api/exchange-requests/"+d.requestId()+"/escrow-case";
    }

    private JsonNode party(Deal d, TestUser actor, String action, String text, int statusCode) throws Exception {
        var result=mockMvc.perform(as(actor,withJson(post(partyUrl(d)),Map.of("action",action,"text",text))))
                .andExpect(status().is(statusCode));
        return statusCode==200 ? read(result) : null;
    }

    private void staff(Deal d, TestUser actor, String action, int statusCode) throws Exception {
        mockMvc.perform(as(actor,withJson(post(CASES+"/"+d.requestId()),
                Map.of("action",action,"note","Đã đối chiếu chứng cứ","confirmAmount",510000))))
                .andExpect(status().is(statusCode));
    }

    private Deal held(TestUser admin, boolean delivered) throws Exception {
        Deal d=acceptedDeal("SALE",510000);
        String ref=begin(d);
        report(d,ref);
        check(admin,ref,204);
        if (delivered) {
            verifyHandover(d);
            mockMvc.perform(as(d.buyer(),withJson(post("/api/exchange-requests/{id}/dispute",d.requestId()),
                    Map.of("reason","DAMAGED","description","Tai nghe bị hỏng một bên")))).andExpect(status().isCreated());
        } else {
            mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/complete",d.requestId()))).andExpect(status().isOk());
            mockMvc.perform(as(d.buyer(),post("/api/exchange-requests/{id}/cancel",d.requestId()))).andExpect(status().isOk());
        }
        return d;
    }

    @Test
    void staffCanReviewButOnlyIndependentAdminCanMoveFundsOnce() throws Exception {
        var admin=admin();
        var mod=withRole(registerVerifiedUser("Moderator"),"ROLE_MODERATOR");
        Deal d=held(admin,true);
        staff(d,d.buyer(),"TAKE",403);
        staff(d,withRole(d.seller(),"ROLE_MODERATOR"),"TAKE",403);
        mockMvc.perform(as(mod,get(CASES))).andExpect(status().isOk()).andExpect(jsonPath("$.totals.frozen").isNumber());
        var id=read(mockMvc.perform(as(mod,get(CASES+"/"+d.requestId())))).path("row").path("disputeId").asLong();
        mockMvc.perform(as(mod,withJson(post("/api/moderation/disputes/{id}/resolve",id),Map.of("buyerWins",false))))
                .andExpect(status().isConflict());
        staff(d,mod,"TAKE",204);
        staff(d,mod,"ASK_BOTH",204);
        party(d,d.seller(),"REPLY","Đã gửi bằng chứng",200);
        staff(d,mod,"PROPOSE_SELLER",204);
        staff(d,mod,"PAY_SELLER",403);
        mockMvc.perform(as(d.buyer(),get(partyUrl(d)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.row.claimedBy").doesNotExist())
                .andExpect(jsonPath("$.events[?(@.action=='PROPOSE_SELLER')]").isEmpty());
        mockMvc.perform(as(admin,get(partyUrl(d)))).andExpect(status().isNoContent())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
        party(d,admin,"WAIVE","",403);
        party(d,registerVerifiedUser("Stranger"),"WAIVE","",404);
        staff(d,admin,"NOT_DELIVERED",409);
        mockMvc.perform(as(admin,withJson(post(CASES+"/"+d.requestId()),Map.of("action","PAY_SELLER","note"," "))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(admin,withJson(post(CASES+"/"+d.requestId()),
                Map.of("action","PAY_SELLER","note","Đã kiểm tra","confirmAmount",1)))).andExpect(status().isConflict());
        staff(d,admin,"PAY_SELLER",204);
        staff(d,admin,"PAY_SELLER",409);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(510000);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isZero();
        mockMvc.perform(as(d.buyer(),get(partyUrl(d)))).andExpect(jsonPath("$.row.verdict").value("RESOLVED_FOR_SELLER"))
                .andExpect(jsonPath("$.row.state").value("RELEASED"));
    }

    @Test
    void buyerRefundRequiresReverseCodeWithExpiryAttemptLimitAndNoReplay() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        staff(d,admin,"TAKE",204);
        staff(d,admin,"REQUIRE_RETURN",204);
        age(d,80);
        staff(d,admin,"REQUIRE_RETURN",409);
        party(d,d.seller(),"ISSUE","",409);
        String code=party(d,d.buyer(),"ISSUE","",200).path("code").asString();
        party(d,d.buyer(),"CONFIRM",code,409);
        jdbcTemplate.update("UPDATE sim_cases SET return_until=NOW()-INTERVAL 1 MINUTE WHERE payment_id=(SELECT id FROM payments WHERE exchange_request_id=?)",d.requestId());
        party(d,d.seller(),"CONFIRM",code,409);
        code=party(d,d.buyer(),"ISSUE","",200).path("code").asString();
        for (int i=0;i<5;i++) party(d,d.seller(),"CONFIRM","wrong",400);
        party(d,d.seller(),"CONFIRM",code,409);
        assertThat(wallets.member(d.buyer().id(),0).frozen()).isEqualTo(510000);
        code=party(d,d.buyer(),"ISSUE","",200).path("code").asString();
        party(d,d.seller(),"CONFIRM",code,200);
        party(d,d.seller(),"CONFIRM",code,409);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(510000);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isZero();
        mockMvc.perform(as(d.buyer(),get(partyUrl(d)))).andExpect(jsonPath("$.row.verdict").value("RESOLVED_FOR_BUYER"));
    }

    @Test
    void adminCanPaySellerWhenBuyerFailsToReturnAndInvalidatesReturnCode() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        staff(d,admin,"TAKE",204);
        staff(d,admin,"REQUIRE_RETURN",204);
        String code=party(d,d.buyer(),"ISSUE","",200).path("code").asString();
        staff(d,admin,"PAY_SELLER",204);
        party(d,d.seller(),"CONFIRM",code,409);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(510000);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isZero();
        assertThat(wallets.member(d.buyer().id(),0).frozen()).isZero();
        mockMvc.perform(as(d.buyer(),get(partyUrl(d))))
                .andExpect(jsonPath("$.row.stage").value("DONE"))
                .andExpect(jsonPath("$.row.state").value("RELEASED"))
                .andExpect(jsonPath("$.row.verdict").value("RESOLVED_FOR_SELLER"));
        var line=lookup(admin,"#"+d.requestId());
        assertThat(line.issue()).isNull();
        assertThat(line.followUp()).isNull();
        // A pre-existing RESOLVED_FOR_BUYER verdict must still block PAY_SELLER even in RETURN.
        Deal locked=held(admin,true);
        jdbcTemplate.update("UPDATE disputes SET status='RESOLVED_FOR_BUYER' WHERE exchange_request_id=?",locked.requestId());
        staff(locked,admin,"TAKE",204);
        staff(locked,admin,"REQUIRE_RETURN",204);
        staff(locked,admin,"PAY_SELLER",409);
    }

    @Test
    void deliveryReviewLocksCancellationAndClosesWithoutInventingVerification() throws Exception {
        var admin=admin();
        for (boolean refund : new boolean[]{true,false}) {
            Deal d=held(admin,false);
            staff(d,admin,"TAKE",204);
            mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/cancel",d.requestId()))).andExpect(status().isConflict());
            mockMvc.perform(as(d.seller(),post("/api/exchange-requests/{id}/handover-code",d.requestId()))).andExpect(status().isConflict());
            staff(d,admin,refund ? "NOT_DELIVERED" : "PAY_SELLER",204);
            mockMvc.perform(as(d.buyer(),get("/api/exchange-requests/{id}",d.requestId())))
                    .andExpect(jsonPath("$.status").value(refund ? "CANCELLED" : "COMPLETED"))
                    .andExpect(jsonPath("$.handoverVerified").value(false));
            assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(refund ? 510000 : 0);
            assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(refund ? 0 : 510000);
        }
    }

    @Test
    void waiverRequiresBothPartiesAndCompetingDecisionsCannotDoubleCredit() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        staff(d,admin,"TAKE",204);
        party(d,d.buyer(),"WAIVE","",200);
        staff(d,admin,"WAIVED_REFUND",409);
        party(d,d.seller(),"WAIVE","",200);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> decide=() -> mockMvc.perform(as(admin,withJson(post(CASES+"/"+d.requestId()),
                    Map.of("action","WAIVED_REFUND","note","Hai bên đồng thuận","confirmAmount",510000))))
                    .andReturn().getResponse().getStatus();
            var a=pool.submit(decide);
            var b=pool.submit(decide);
            assertThat(java.util.List.of(a.get(),b.get())).containsExactlyInAnyOrder(204,409);
        }
        assertThat(wallets.member(d.buyer().id(),0).events()).hasSize(1);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(510000);
    }

    @Test
    void refusedReturnRequiresFreshProofAndAdminVerification() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        staff(d,admin,"TAKE",204);
        staff(d,admin,"REQUIRE_RETURN",204);
        staff(d,admin,"VERIFY_RETURN",409);
        party(d,d.buyer(),"REFUSAL","Người bán từ chối nhận",409);
        byte[] video=new byte[512];
        video[3]=0x20;
        System.arraycopy("ftypisom".getBytes(java.nio.charset.StandardCharsets.US_ASCII),0,video,4,8);
        var request=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(
                "/api/exchange-requests/{id}/evidence",d.requestId());
        request.file(new org.springframework.mock.web.MockMultipartFile("file","return.mp4","video/mp4",video));
        request.header("Authorization","Bearer "+d.buyer().accessToken());
        mockMvc.perform(request).andExpect(status().isCreated());
        party(d,d.buyer(),"REFUSAL","Người bán từ chối nhận",200);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isZero();
        staff(d,admin,"VERIFY_RETURN",204);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(510000);
    }

    @Test
    void earlierVerdictNeedsExplicitAdminActionAndCannotBeReversed() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        jdbcTemplate.update("UPDATE disputes SET status='RESOLVED_FOR_SELLER' WHERE exchange_request_id=?",d.requestId());
        staff(d,admin,"TAKE",204);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isZero();
        staff(d,admin,"REQUIRE_RETURN",409);
        staff(d,admin,"PAY_SELLER",204);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(510000);
        assertThat(wallets.member(d.seller().id(),0).events().getFirst().action()).isEqualTo("CASE_SALE");
    }

    @Test
    void creditFailureRollsBackVerdictAndLeavesFundsFrozen() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        staff(d,admin,"TAKE",204);
        jdbcTemplate.update("INSERT INTO sim_wallets(user_id,available) VALUES (?,9007199254740991)",d.seller().id());
        staff(d,admin,"PAY_SELLER",409);
        mockMvc.perform(as(admin,get(CASES+"/"+d.requestId())))
                .andExpect(jsonPath("$.row.stage").value("TAKEN"))
                .andExpect(jsonPath("$.row.verdict").value("OPEN"))
                .andExpect(jsonPath("$.row.state").value("FROZEN"))
                .andExpect(jsonPath("$.events[?(@.action=='PAY_SELLER')]").isEmpty());
        jdbcTemplate.update("DELETE FROM sim_wallets WHERE user_id=?",d.seller().id());
        staff(d,admin,"PAY_SELLER",204);
        assertThat(wallets.member(d.seller().id(),0).events()).hasSize(1);
    }

    @Autowired private com.campusflow.wallet.FinanceAudit audit;
    @Autowired private com.campusflow.payment.service.EscrowSchedule schedule;

    private com.campusflow.wallet.FinanceAudit.Line lookup(TestUser admin,String ref) {
        var report=audit.report(admin.id(),ref,com.campusflow.wallet.FinanceAudit.Filter.ALL,0);
        assertThat(report.total()).isOne();
        return report.rows().getFirst();
    }

    @Test
    void readOnlyAuditLocatesBrokenCreditAndRecipientWithoutChangingMoney() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        var ref=lookup(admin,"#"+d.requestId()).ref();
        assertThat(lookup(admin,ref).followUp()).isEqualTo("REVIEW");
        staff(d,admin,"TAKE",204);
        staff(d,admin,"PAY_SELLER",204);
        var line=lookup(admin,ref);
        assertThat(line.issue()).isNull();
        assertThat(line.actual()).isEqualTo(line.amount());
        assertThat(line.userId()).isEqualTo(d.seller().id());
        assertThat(lookup(admin,line.bankRef()).ref()).isEqualTo(ref);
        var history=audit.timeline(admin.id(),com.campusflow.wallet.FinanceAudit.Source.PAYMENT,line.id(),0);
        assertThat(history).extracting(e->e.action()).contains("TAKE","PAY_SELLER","CASE_SALE","RELEASED");
        assertThat(history.getFirst().at()).isEqualTo(line.updatedAt());
        assertThat(line.updatedAt()).isBetween(Instant.now().minusSeconds(120),Instant.now().plusSeconds(5));
        // Controlled fault injection, always restore the fixture for the shared test database.
        Long ledger=jdbcTemplate.queryForObject("SELECT id FROM sim_wallet_events WHERE payment_id=?",Long.class,line.id());
        try {
            jdbcTemplate.update("UPDATE sim_wallet_events SET available_delta=available_delta-1 WHERE id=?",ledger);
            assertThat(lookup(admin,ref).issue()).isEqualTo("AMOUNT");
            assertThat(lookup(admin,"U-"+d.seller().id()).issue()).isEqualTo("BALANCE");
            jdbcTemplate.update("UPDATE sim_wallet_events SET payment_id=NULL WHERE id=?",ledger);
            assertThat(lookup(admin,ref).issue()).isEqualTo("NO_CREDIT");
            jdbcTemplate.update("INSERT INTO sim_wallets(user_id) VALUES (?)",d.buyer().id());
            jdbcTemplate.update("UPDATE sim_wallet_events SET payment_id=?,user_id=? WHERE id=?",line.id(),d.buyer().id(),ledger);
            assertThat(lookup(admin,ref).issue()).isEqualTo("RECIPIENT");
            assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(510000);
        } finally {
            jdbcTemplate.update("UPDATE sim_wallet_events SET payment_id=?,user_id=?,available_delta=? WHERE id=?",
                    line.id(),d.seller().id(),line.amount(),ledger);
        }
        assertThat(lookup(admin,ref).issue()).isNull();
    }

    @Test
    void bulkExpiryKeepsReportedAttemptsAndClosesBothUnreportedRecords() throws Exception {
        TestUser admin=admin();
        Deal a=acceptedDeal("SALE",270000),b=acceptedDeal("SALE",280000);
        String unreported=begin(a),reported=begin(b);
        report(b,reported);
        jdbcTemplate.update("UPDATE payments SET expires_at=NOW()-INTERVAL 1 HOUR WHERE txn_ref IN (?,?)",unreported,reported);
        paymentService.expireAbandoned(Instant.now());
        var expired=lookup(admin,unreported);
        assertThat(expired.state()).isEqualTo("EXPIRED");
        assertThat(expired.issue()).isNull();
        assertThat(lookup(admin,reported).state()).isEqualTo("REPORTED");
        check(admin,reported,204);
        assertThat(lookup(admin,reported).issue()).isNull();
    }

    @Test
    void revokedModeratorCannotReadOrTakeCasesUsingTheOldSession() throws Exception {
        var admin=admin();
        var mod=withRole(registerVerifiedUser("FormerMod"),"ROLE_MODERATOR");
        Deal d=held(admin,true);
        mockMvc.perform(as(mod,get(CASES))).andExpect(status().isOk());
        jdbcTemplate.update("DELETE FROM user_roles WHERE user_id=? AND role_id=(SELECT id FROM roles WHERE name='ROLE_MODERATOR')",mod.id());
        mockMvc.perform(as(mod,get(CASES))).andExpect(status().isForbidden());
        mockMvc.perform(as(mod,get(CASES+"/"+d.requestId()))).andExpect(status().isForbidden());
        staff(d,mod,"TAKE",403);
        Long disputeId=jdbcTemplate.queryForObject("SELECT id FROM disputes WHERE exchange_request_id=?",Long.class,d.requestId());
        String path="/api/moderation/disputes";
        for (String suffix : java.util.List.of("", "/"+disputeId, "/"+disputeId+"/chat", "/"+disputeId+"/tickets")) {
            mockMvc.perform(as(mod,get(path+suffix))).andExpect(status().isForbidden());
        }
        mockMvc.perform(as(mod,withJson(post(path+"/"+disputeId+"/resolve"),Map.of("buyerWins",true))))
                .andExpect(status().isForbidden());
        staff(d,admin,"TAKE",204);
    }

    private java.util.List<Integer> parallel(java.util.concurrent.Callable<Integer> a,
                                            java.util.concurrent.Callable<Integer> b) throws Exception {
        var start=new java.util.concurrent.CyclicBarrier(2);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first=pool.submit(() -> { start.await(); return a.call(); });
            var second=pool.submit(() -> { start.await(); return b.call(); });
            return java.util.List.of(first.get(),second.get());
        }
    }

    @Test
    void concurrentCancelAndCodeHaveOneOutcome() throws Exception {
        Deal d=acceptedDeal("SALE",240000);
        String ref=begin(d);
        var admin=admin();
        report(d,ref);
        check(admin,ref,204);
        String url="/api/exchange-requests/"+d.requestId();
        String code=read(mockMvc.perform(as(d.seller(),post(url+"/handover-code")))).path("code").asString();
        var statuses=parallel(
                () -> mockMvc.perform(as(d.buyer(),post(url+"/cancel"))).andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(as(d.buyer(),withJson(post(url+"/confirm-handover"),Map.of("code",code))))
                        .andReturn().getResponse().getStatus());
        assertThat(statuses).containsExactlyInAnyOrder(200,409);
        var line=lookup(admin,ref);
        assertThat(line.state()).isIn("WAITING","REFUNDED");
        assertThat(line.issue()).isNull();
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(line.state().equals("REFUNDED") ? 240000 : 0);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isZero();
    }

    @Test
    void overdueSchedulerRecoversAfterRollbackAndCannotPayTwice() throws Exception {
        Deal d=acceptedDeal("SALE",230000);
        String ref=begin(d);
        var admin=admin();
        report(d,ref);
        check(admin,ref,204);
        verifyHandover(d);
        age(d,74);
        assertThat(lookup(admin,ref).followUp()).isEqualTo("OVERDUE");
        var tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.executeWithoutResult(status -> {
            escrow.advance(ref);
            status.setRollbackOnly();
        });
        assertThat(lookup(admin,ref).state()).isEqualTo("WAITING");
        assertThat(wallets.member(d.seller().id(),0).events()).isEmpty();
        schedule.run();
        schedule.run();
        assertThat(lookup(admin,ref).issue()).isNull();
        assertThat(wallets.member(d.seller().id(),0).events()).hasSize(1);
        assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(230000);
    }

    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void deadlineAndComplaintCannotBothWin() throws Exception {
        var admin=admin();
        for (int hours : new int[]{71,73}) {
            Deal d=acceptedDeal("SALE",330000);
            String ref=begin(d);
            report(d,ref);
            check(admin,ref,204);
            verifyHandover(d);
            age(d,hours);
            var result=parallel(() -> mockMvc.perform(as(d.buyer(),withJson(
                    post("/api/exchange-requests/{id}/dispute",d.requestId()),
                    Map.of("reason","DAMAGED","description","Tai nghe bị hỏng khi mở hộp"))))
                    .andReturn().getResponse().getStatus(), () -> { escrow.advance(ref); return 0; });
            assertThat(result.getFirst()).isEqualTo(hours<72 ? 201 : 409);
            assertThat(lookup(admin,ref).state()).isEqualTo(hours<72 ? "FROZEN" : "RELEASED");
            assertThat(wallets.member(d.seller().id(),0).balance().available()).isEqualTo(hours<72 ? 0 : 330000);
        }
    }

    @Test
    void simultaneousReturnAndWaiverCannotRefundTwice() throws Exception {
        var admin=admin();
        Deal d=held(admin,true);
        staff(d,admin,"TAKE",204);
        staff(d,admin,"REQUIRE_RETURN",204);
        party(d,d.buyer(),"WAIVE","",200);
        party(d,d.seller(),"WAIVE","",200);
        String code=party(d,d.buyer(),"ISSUE","",200).path("code").asString();
        var responses=parallel(
                () -> mockMvc.perform(as(admin,withJson(post(CASES+"/"+d.requestId()),
                        Map.of("action","WAIVED_REFUND","note","Hai bên đồng ý","confirmAmount",510000))))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(as(d.seller(),withJson(post(partyUrl(d)),Map.of("action","CONFIRM","text",code))))
                        .andReturn().getResponse().getStatus());
        assertThat(responses).contains(409).containsAnyOf(200,204);
        assertThat(wallets.member(d.buyer().id(),0).events()).hasSize(1);
        assertThat(wallets.member(d.buyer().id(),0).balance().available()).isEqualTo(510000);
        assertThat(lookup(admin,"#"+d.requestId()).issue()).isNull();
    }
}
