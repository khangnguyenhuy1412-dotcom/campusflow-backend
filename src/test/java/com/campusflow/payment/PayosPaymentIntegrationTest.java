package com.campusflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.payment.gateway.payos.PayosClient;
import com.campusflow.payment.gateway.payos.PayosProperties;
import com.campusflow.payment.gateway.payos.PayosSignature;
import com.campusflow.support.IntegrationTest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real-money payments through payOS, with payOS itself replaced by a fake (no network). Webhooks are
 * signed with the test checksum key exactly as payOS signs them. It needs its own Spring context (payOS as the
 * active provider); {@link DirtiesContext} closes it, and its MySQL container, as soon as the class is done, so
 * the suite never keeps two databases running at once.
 */
@DirtiesContext
@TestPropertySource(properties = "app.payment.provider=payos")
@Import(PayosPaymentIntegrationTest.FakePayosConfig.class)
class PayosPaymentIntegrationTest extends IntegrationTest {

    private static final String CHECKSUM_KEY = "test-checksum-key";

    @Autowired
    private FakePayosClient payos;

    @Autowired
    private com.campusflow.exchange.service.ExchangeService exchangeService;

    @TestConfiguration(proxyBeanMethods = false)
    static class FakePayosConfig {

        @Bean
        @Primary
        FakePayosClient fakePayosClient(PayosProperties properties, JsonMapper jsonMapper) {
            return new FakePayosClient(properties, jsonMapper);
        }
    }

    /** Records what the app asked payOS and answers like payOS would. */
    static class FakePayosClient extends PayosClient {

        record Created(long orderCode, long amount, String description, String returnUrl) {
        }

        final List<Created> created = new CopyOnWriteArrayList<>();
        final List<Long> cancelled = new CopyOnWriteArrayList<>();
        volatile PaymentInfo info = new PaymentInfo("PENDING", 0, 0, List.of());

        FakePayosClient(PayosProperties properties, JsonMapper jsonMapper) {
            super(properties, jsonMapper);
        }

        @Override
        public Link createLink(long orderCode, long amount, String description, String returnUrl, String cancelUrl,
                long expiresAtEpochSecond) {
            created.add(new Created(orderCode, amount, description, returnUrl));
            return new Link("https://pay.payos.vn/web/link" + orderCode, "link" + orderCode, "000201...");
        }

        @Override
        public PaymentInfo paymentInfo(long orderCode) {
            return info;
        }

        @Override
        public void cancel(long orderCode, String reason) {
            cancelled.add(orderCode);
        }
    }

    private record Deal(TestUser seller, TestUser buyer, long requestId) {
    }

    @BeforeEach
    void resetFake() {
        payos.created.clear();
        payos.cancelled.clear();
        payos.info = new PayosClient.PaymentInfo("PENDING", 0, 0, List.of());
    }

    private Deal acceptedDeal(int price) throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2,
                "title", "Máy tính Casio", "description", "Còn tốt", "itemType", "SALE", "price", price,
                "condition", "USED")))).andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        return new Deal(seller, buyer, requestId);
    }

    private String startPayment(Deal deal) throws Exception {
        return read(mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/payment", deal.requestId())))
                .andExpect(status().isOk())).path("txnRef").asString();
    }

    private long orderCodeOf(String txnRef) {
        return jdbcTemplate.queryForObject("select order_code from payments where txn_ref = ?", Long.class, txnRef);
    }

    /** POSTs a webhook like payOS: no login, "data" signed with the checksum key (or a wrong key). */
    private void webhook(long orderCode, long amount, String key, int expectedStatus) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderCode", orderCode);
        data.put("amount", amount);
        data.put("description", "CF1234567");
        data.put("accountNumber", "0862935137");
        data.put("reference", "FT" + orderCode);
        data.put("transactionDateTime", "2026-12-14 20:15:00");
        data.put("currency", "VND");
        data.put("paymentLinkId", "link" + orderCode);
        data.put("code", "00");
        data.put("desc", "success");
        data.put("counterAccountName", null);
        JsonNode dataNode = jsonMapper.valueToTree(data);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", "00");
        body.put("desc", "success");
        body.put("success", true);
        body.put("data", data);
        body.put("signature", PayosSignature.forData(dataNode, key));
        mockMvc.perform(post("/api/payments/payos/webhook").contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().is(expectedStatus));
    }

    private String statusOf(TestUser user, String txnRef) throws Exception {
        return read(mockMvc.perform(as(user, get("/api/payments/{ref}", txnRef))).andExpect(status().isOk()))
                .path("status").asString();
    }

    @Test
    void buyerPaysThroughPayosAndTheMoneyWaitsForAnAdminAfterTheHandOver() throws Exception {
        Deal deal = acceptedDeal(450000);
        JsonNode payment = read(mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/payment", deal.requestId())))
                .andExpect(status().isOk()));
        String ref = payment.path("txnRef").asString();
        long orderCode = orderCodeOf(ref);

        assertThat(payment.path("provider").asString()).isEqualTo("PAYOS");
        assertThat(payment.path("checkoutUrl").asString()).isEqualTo("https://pay.payos.vn/web/link" + orderCode);
        assertThat(payos.created).singleElement().satisfies(created -> {
            assertThat(created.amount()).isEqualTo(450000);
            assertThat(created.description()).hasSize(9).startsWith("CF");
            assertThat(created.returnUrl()).isEqualTo("http://localhost:5173/payments/" + ref);
        });
        // Pressing "pay" again reuses the same payOS link
        assertThat(startPayment(deal)).isEqualTo(ref);
        assertThat(payos.created).hasSize(1);
        // The simulator cannot mark a real payment as paid
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/payments/{ref}/mock-result", ref), Map.of("success", true))))
                .andExpect(status().isNotFound());

        // A forged webhook (wrong key) changes nothing; the real one marks the money as held
        webhook(orderCode, 450000, "attacker-key", 400);
        assertThat(statusOf(deal.buyer(), ref)).isEqualTo("PENDING");
        webhook(orderCode, 450000, CHECKSUM_KEY, 200);
        webhook(orderCode, 450000, CHECKSUM_KEY, 200);
        mockMvc.perform(as(deal.seller(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.paidAmount").value(450000));
        assertThat(jdbcTemplate.queryForObject("select gateway_reference from payments where txn_ref = ?",
                String.class, ref)).isEqualTo("FT" + orderCode);

        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/delivered", deal.requestId())))
                .andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/received", deal.requestId())))
                .andExpect(status().isOk());
        // Real money is not "settled" by a status change: it waits for an admin to pay the seller
        assertThat(statusOf(deal.seller(), ref)).isEqualTo("RELEASE_PENDING");
    }

    @Test
    void cancellingAfterPayingQueuesARefundAndUnpaidLinksAreCancelledOnPayos() throws Exception {
        Deal paid = acceptedDeal(120000);
        String paidRef = startPayment(paid);
        webhook(orderCodeOf(paidRef), 120000, CHECKSUM_KEY, 200);
        mockMvc.perform(as(paid.seller(), post("/api/exchange-requests/{id}/cancel", paid.requestId())))
                .andExpect(status().isOk());
        mockMvc.perform(as(paid.buyer(), get("/api/payments/{ref}", paidRef)))
                .andExpect(jsonPath("$.status").value("REFUND_PENDING"))
                .andExpect(jsonPath("$.note").isNotEmpty());

        Deal unpaid = acceptedDeal(90000);
        String unpaidRef = startPayment(unpaid);
        long unpaidOrder = orderCodeOf(unpaidRef);
        mockMvc.perform(as(unpaid.buyer(), post("/api/exchange-requests/{id}/cancel", unpaid.requestId())))
                .andExpect(status().isOk());
        assertThat(statusOf(unpaid.buyer(), unpaidRef)).isEqualTo("EXPIRED");
        assertThat(payos.cancelled).contains(unpaidOrder);

        // The buyer's transfer still arrives after the cancel: the money is recorded and queued for a refund
        webhook(unpaidOrder, 90000, CHECKSUM_KEY, 200);
        assertThat(statusOf(unpaid.buyer(), unpaidRef)).isEqualTo("REFUND_PENDING");
    }

    @Test
    void aWrongAmountIsNotTreatedAsPaid() throws Exception {
        Deal deal = acceptedDeal(200000);
        String ref = startPayment(deal);
        webhook(orderCodeOf(ref), 20000, CHECKSUM_KEY, 200);
        mockMvc.perform(as(deal.buyer(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("REFUND_PENDING"))
                .andExpect(jsonPath("$.paidAmount").value(20000));
        // The deal can still be paid properly
        String retry = startPayment(deal);
        assertThat(retry).isNotEqualTo(ref);
    }

    @Test
    void backFromPayosTheBuyerCanAskPayosDirectlyWhenTheWebhookIsLate() throws Exception {
        Deal deal = acceptedDeal(300000);
        String ref = startPayment(deal);
        mockMvc.perform(as(deal.buyer(), post("/api/payments/{ref}/check", ref)))
                .andExpect(jsonPath("$.status").value("PENDING"));

        payos.info = new PayosClient.PaymentInfo("PAID", 300000, 300000,
                new ArrayList<>(List.of(new PayosClient.Transaction(300000, "FT999", "2026-12-14 20:20:00"))));
        mockMvc.perform(as(deal.buyer(), post("/api/payments/{ref}/check", ref)))
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.checkoutUrl").doesNotExist());
        // The webhook arriving afterwards changes nothing
        webhook(orderCodeOf(ref), 300000, CHECKSUM_KEY, 200);
        assertThat(statusOf(deal.buyer(), ref)).isEqualTo("PAID");
    }

    @Test
    void webhooksForUnknownOrdersOrUnsignedBodiesAreHandledSafely() throws Exception {
        // payOS sends a sample order when the webhook URL is registered: answer 2xx
        webhook(123, 3000, CHECKSUM_KEY, 200);
        mockMvc.perform(post("/api/payments/payos/webhook").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/payments/payos/webhook").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"orderCode\":1},\"signature\":\"abc\"}"))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ shipping, problems and payouts

    private Deal acceptedShippingDeal(int price) throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2,
                "title", "Tai nghe Sony", "description", "Còn tốt", "itemType", "SALE", "price", price,
                "condition", "USED", "shippingAvailable", true)))).andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId,
                        "deliveryMethod", "SHIPPING", "shippingAddress", "Nguyễn Văn A, 0901234567, 227 Nguyễn Văn Cừ, Q5, TP.HCM"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryMethod").value("SHIPPING"))
                .andExpect(jsonPath("$.amountDue").value(price))
                .andExpect(jsonPath("$.payBy").isNotEmpty());
        return new Deal(seller, buyer, requestId);
    }

    private TestUser admin() throws Exception {
        return withRole(registerVerifiedUser("Admin"), "ROLE_ADMIN");
    }

    private JsonNode queue(TestUser admin, String type) throws Exception {
        return read(mockMvc.perform(as(admin, get("/api/admin/payouts").param("type", type))).andExpect(status().isOk()));
    }

    private JsonNode entryFor(JsonNode queue, String txnRef) {
        for (JsonNode entry : queue) {
            if (entry.path("txnRef").asString().equals(txnRef)) {
                return entry;
            }
        }
        throw new AssertionError("Not in the queue: " + txnRef);
    }

    private void addPayoutAccount(TestUser user) throws Exception {
        mockMvc.perform(as(user, withJson(put("/api/users/me/payout-account"),
                        Map.of("bankName", "Vietcombank", "accountNumber", "0123456789"))))
                .andExpect(status().isOk());
        // An account saved a while ago (no "changed recently" flag)
        jdbcTemplate.update("update payout_accounts set updated_at = ? where user_id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(2))), user.id());
    }

    @Test
    void shippingDealIsPaidUpFrontShowsTheQrAndShipsOnlyAfterPayment() throws Exception {
        Deal deal = acceptedShippingDeal(150000);
        // The seller sees the address while the deal is open
        mockMvc.perform(as(deal.seller(), get("/api/exchange-requests/{id}", deal.requestId())))
                .andExpect(jsonPath("$.shippingAddress").value(org.hamcrest.Matchers.containsString("227 Nguyễn Văn Cừ")));
        // Nothing is shipped before the money arrived
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/shipped", deal.requestId()),
                Map.of("carrier", "GHN", "trackingCode", "GHN123456")))).andExpect(status().isConflict());

        JsonNode payment = read(mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/payment", deal.requestId())))
                .andExpect(status().isOk()));
        // The shipping fee is paid to the courier on delivery, not through CampusFlow
        assertThat(payment.path("amount").asLong()).isEqualTo(150000);
        assertThat(payment.path("qrCode").asString()).isEqualTo("000201...");
        assertThat(payos.created).singleElement().satisfies(created -> assertThat(created.amount()).isEqualTo(150000));
        String ref = payment.path("txnRef").asString();
        webhook(orderCodeOf(ref), 150000, CHECKSUM_KEY, 200);
        assertThat(jdbcTemplate.queryForObject("select count(*) from notifications where recipient_id = ? and type = 'PAYMENT_RECEIVED'",
                Integer.class, deal.seller().id())).isEqualTo(1);

        // The buyer cannot cancel once the parcel left
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/delivered", deal.requestId())))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/shipped", deal.requestId()),
                        Map.of("carrier", "GHN", "trackingCode", "ghn123456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingCode").value("GHN123456"))
                .andExpect(jsonPath("$.deliveredAt").isNotEmpty());
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/cancel", deal.requestId())))
                .andExpect(status().isConflict());

        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/received", deal.requestId())))
                .andExpect(status().isOk());
        assertThat(statusOf(deal.seller(), ref)).isEqualTo("RELEASE_PENDING");
        // The address is hidden from the seller once the deal ended
        mockMvc.perform(as(deal.seller(), get("/api/exchange-requests/{id}", deal.requestId())))
                .andExpect(jsonPath("$.shippingAddress").doesNotExist());
    }

    @Test
    void shippingIsOnlyForListingsThatShipAndNeedsAnAddress() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long giveaway = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2,
                "title", "Sách cũ", "description", "Tặng", "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", giveaway,
                "deliveryMethod", "SHIPPING", "shippingAddress", "Nguyễn Văn A, 0901234567, Q5"))))
                .andExpect(status().isBadRequest());
        long noShipping = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2,
                "title", "Đèn bàn", "description", "Tốt", "itemType", "SALE", "price", 50000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", noShipping,
                "deliveryMethod", "SHIPPING", "shippingAddress", "Nguyễn Văn A, 0901234567, Q5"))))
                .andExpect(status().isBadRequest());
        long ships = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2,
                "title", "Quạt bàn", "description", "Tốt", "itemType", "SALE", "price", 50000, "condition", "USED",
                "shippingAvailable", true)))).andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", ships,
                "deliveryMethod", "SHIPPING")))).andExpect(status().isBadRequest());
    }

    @Test
    void aReportedProblemReachesStaffWithTheDealAndTheAdminRefundsByHand() throws Exception {
        Deal deal = acceptedDeal(250000);
        String ref = startPayment(deal);
        webhook(orderCodeOf(ref), 250000, CHECKSUM_KEY, 200);
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/delivered", deal.requestId())))
                .andExpect(status().isOk());

        // The buyer reports a problem: a ticket linked to the deal, and the deal stops completing by itself
        JsonNode ticket = read(mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/problems",
                        deal.requestId()), Map.of("reason", "NOT_AS_DESCRIBED", "message", "Máy bị nứt màn hình, khác ảnh"))))
                .andExpect(status().isCreated()));
        assertThat(ticket.path("relatedExchangeId").asLong()).isEqualTo(deal.requestId());
        assertThat(ticket.path("category").asString()).isEqualTo("NOT_AS_DESCRIBED");
        // A second report joins the same conversation
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/problems", deal.requestId()),
                        Map.of("reason", "WANT_REFUND", "message", "Mình muốn trả lại và nhận lại tiền"))))
                .andExpect(jsonPath("$.id").value(ticket.path("id").asLong()));
        assertThat(jdbcTemplate.queryForObject("select receiver_objected from exchange_requests where id = ?",
                Boolean.class, deal.requestId())).isTrue();
        // Strangers cannot report someone else's deal
        TestUser stranger = registerVerifiedUser("Stranger");
        mockMvc.perform(as(stranger, withJson(post("/api/exchange-requests/{id}/problems", deal.requestId()),
                Map.of("reason", "OTHER", "message", "Không liên quan gì cả")))).andExpect(status().isNotFound());

        TestUser admin = admin();
        mockMvc.perform(as(admin, get("/api/moderation/exchanges/{id}", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments[0].status").value("PAID"))
                .andExpect(jsonPath("$.tickets[0].category").value("WANT_REFUND"));
        // Students cannot use the staff view or decide deals
        mockMvc.perform(as(deal.buyer(), get("/api/moderation/exchanges/{id}", deal.requestId())))
                .andExpect(status().isForbidden());

        mockMvc.perform(as(admin, withJson(post("/api/moderation/exchanges/{id}/decision", deal.requestId()),
                        Map.of("outcome", "REFUND_BUYER", "reason", "Đồ không đúng mô tả, có ảnh chứng minh"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deal.status").value("CANCELLED"));
        assertThat(statusOf(deal.buyer(), ref)).isEqualTo("REFUND_PENDING");

        // The refund waits until the buyer added a bank account
        JsonNode entry = entryFor(queue(admin, "refund"), ref);
        assertThat(entry.path("recipientId").asLong()).isEqualTo(deal.buyer().id());
        assertThat(entry.path("blockedReason").asString()).contains("bank account");
        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", entry.path("paymentId").asLong()),
                Map.of("reference", "FT-REFUND-1")))).andExpect(status().isConflict());

        // A freshly added account can be paid right away; the owner is told and admins see a flag
        mockMvc.perform(as(deal.buyer(), withJson(put("/api/users/me/payout-account"),
                        Map.of("bankName", "Vietcombank", "accountNumber", "0123456789"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountHolder").value("BUYER"));
        JsonNode fresh = entryFor(queue(admin, "refund"), ref);
        assertThat(fresh.hasNonNull("blockedReason")).isFalse();
        assertThat(fresh.path("riskFlags").toString()).contains("BANK_ACCOUNT_CHANGED_RECENTLY");
        assertThat(jdbcTemplate.queryForObject("select count(*) from notifications where recipient_id = ? and type = 'PAYOUT_ACCOUNT_CHANGED'",
                Integer.class, deal.buyer().id())).isEqualTo(1);

        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", entry.path("paymentId").asLong()),
                        Map.of("reference", "FT-REFUND-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUNDED"));
        mockMvc.perform(as(deal.buyer(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("REFUNDED"))
                .andExpect(jsonPath("$.refundReference").value("FT-REFUND-1"));
        assertThat(jdbcTemplate.queryForObject("select count(*) from audit_logs where action = 'PAYMENT_REFUNDED' and target_id = ?",
                Integer.class, entry.path("paymentId").asLong())).isEqualTo(1);
        // Recording it twice is refused
        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", entry.path("paymentId").asLong()),
                Map.of("reference", "FT-REFUND-1")))).andExpect(status().isConflict());
    }

    @Test
    void sellerIsPaidOutOnlyWithoutOpenProblemsAndNeverByAStaffMemberOfTheDeal() throws Exception {
        Deal deal = acceptedDeal(80000);
        String ref = startPayment(deal);
        webhook(orderCodeOf(ref), 80000, CHECKSUM_KEY, 200);
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/delivered", deal.requestId())))
                .andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/received", deal.requestId())))
                .andExpect(status().isOk());
        addPayoutAccount(deal.seller());
        long ticketId = read(mockMvc.perform(as(deal.seller(), withJson(post("/api/exchange-requests/{id}/problems",
                        deal.requestId()), Map.of("reason", "OTHER", "message", "Cho mình hỏi khi nào nhận được tiền"))))
                .andExpect(status().isCreated())).path("id").asLong();

        TestUser admin = admin();
        // While the problem is open the payout is held: not in the payout list, only in the read-only held list
        assertThat(queue(admin, "payout").findValues("txnRef").stream().map(JsonNode::asString)).doesNotContain(ref);
        JsonNode entry = entryFor(read(mockMvc.perform(as(admin, get("/api/admin/payouts/held"))).andExpect(status().isOk())), ref);
        assertThat(entry.path("openProblems").asLong()).isEqualTo(1);
        long paymentId = entry.path("paymentId").asLong();
        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", paymentId), Map.of("reference", "FT-OUT-1"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(admin, post("/api/moderation/support-tickets/{id}/close", ticketId))).andExpect(status().isOk());
        entryFor(queue(admin, "payout"), ref);

        // The seller, made admin, cannot pay themselves
        TestUser sellerAdmin = withRole(deal.seller(), "ROLE_ADMIN");
        mockMvc.perform(as(sellerAdmin, withJson(post("/api/admin/payouts/{id}/done", paymentId), Map.of("reference", "FT-OUT-1"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", paymentId), Map.of("reference", "FT-OUT-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"));
        assertThat(jdbcTemplate.queryForObject("select count(*) from notifications where recipient_id = ? and type = 'PAYOUT_SENT'",
                Integer.class, deal.seller().id())).isEqualTo(1);
    }

    @Test
    void aComplaintCanSplitTheMoneyAndSanctionBothSidesInOneDecision() throws Exception {
        Deal deal = acceptedDeal(100000);
        String ref = startPayment(deal);
        webhook(orderCodeOf(ref), 100000, CHECKSUM_KEY, 200);
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/delivered", deal.requestId())))
                .andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/problems", deal.requestId()),
                Map.of("reason", "NOT_AS_DESCRIBED", "message", "Máy có vết nứt không ghi trong mô tả")))).andExpect(status().isCreated());

        TestUser admin = admin();
        // An impossible split is refused and changes nothing
        mockMvc.perform(as(admin, withJson(post("/api/moderation/exchanges/{id}/decision", deal.requestId()),
                Map.of("outcome", "SPLIT", "refundAmount", 100000, "reason", "x")))).andExpect(status().isBadRequest());
        assertThat(statusOf(deal.buyer(), ref)).isEqualTo("PAID");

        mockMvc.perform(as(admin, withJson(post("/api/moderation/exchanges/{id}/decision", deal.requestId()),
                        Map.of("outcome", "SPLIT", "refundAmount", 30000, "reason", "Lỗi nhỏ không được ghi trong mô tả",
                                "sellerSanction", "WARNING", "buyerSanction", "NONE", "closeTickets", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deal.status").value("COMPLETED"))
                .andExpect(jsonPath("$.warnings").isEmpty());
        // The conversation got the decision and was closed; the seller got a warning
        assertThat(jdbcTemplate.queryForObject("select count(*) from support_tickets where related_exchange_id = ? and status = 'OPEN'",
                Integer.class, deal.requestId())).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from deal_strikes where user_id = ? and kind = 'WARNING'",
                Integer.class, deal.seller().id())).isEqualTo(1);

        // First the buyer's part, then the seller's
        addPayoutAccount(deal.buyer());
        addPayoutAccount(deal.seller());
        JsonNode refund = entryFor(queue(admin, "refund"), ref);
        assertThat(refund.path("transferAmount").asLong()).isEqualTo(30000);
        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", refund.path("paymentId").asLong()),
                Map.of("reference", "FT-PART-1")))).andExpect(status().isOk());
        JsonNode payout = entryFor(queue(admin, "payout"), ref);
        assertThat(payout.path("transferAmount").asLong()).isEqualTo(70000);
        mockMvc.perform(as(admin, withJson(post("/api/admin/payouts/{id}/done", payout.path("paymentId").asLong()),
                Map.of("reference", "FT-PART-2")))).andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), get("/api/payments/{ref}", ref)))
                .andExpect(jsonPath("$.status").value("SETTLED"))
                .andExpect(jsonPath("$.refundReference").value("FT-PART-1"))
                .andExpect(jsonPath("$.payoutReference").value("FT-PART-2"));
    }

    @Test
    void aPrepaidDealNotPaidInTimeIsCancelledAndTheBuyerGetsAStrike() throws Exception {
        Deal deal = acceptedShippingDeal(60000);
        exchangeService.cancelUnpaid(java.time.Instant.now().plus(java.time.Duration.ofHours(25)));
        mockMvc.perform(as(deal.buyer(), get("/api/exchange-requests/{id}", deal.requestId())))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbcTemplate.queryForObject("select count(*) from deal_strikes where user_id = ? and kind = 'PAYMENT_OVERDUE'",
                Integer.class, deal.buyer().id())).isEqualTo(1);
        // The seller sees the buyer's record on their next deals
        mockMvc.perform(as(deal.buyer(), get("/api/users/me/trust")))
                .andExpect(jsonPath("$.recentStrikes").value(1));
    }
}
