package com.campusflow.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Whole-queue overviews for staff with AI off: the SQL patterns are found over all data, nothing private
 * (bank numbers, emails) reaches the facts, and only the right staff can ask.
 */
class RiskDigestIntegrationTest extends IntegrationTest {

    private static final String SHARED_ACCOUNT = "0099887766554433";

    /** A finished, paid deal inserted directly: building many of them through the payment flow adds nothing here. */
    private void paidDeal(TestUser buyer, TestUser seller, int n) throws Exception {
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Sách cũ " + n, "description", "Còn mới",
                        "itemType", "SALE", "price", 150_000, "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long dealId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
        jdbcTemplate.update("UPDATE exchange_requests SET status = 'COMPLETED', completed_at = NOW() + INTERVAL 5 MINUTE WHERE id = ?", dealId);
        jdbcTemplate.update("""
                INSERT INTO payments (exchange_request_id, payer_id, payee_id, amount, provider, status, txn_ref, expires_at, paid_at)
                VALUES (?, ?, ?, 150000, 'MOCK', 'SETTLED', ?, NOW() + INTERVAL 1 HOUR, NOW())""",
                dealId, buyer.id(), seller.id(), "DIGEST" + dealId);
    }

    private void bankAccount(TestUser user) {
        jdbcTemplate.update("""
                INSERT INTO payout_accounts (user_id, bank_name, account_number, account_holder, updated_at)
                VALUES (?, 'Vietcombank', ?, 'NGUOI DUNG', NOW())""", user.id(), SHARED_ACCOUNT);
    }

    @Test
    void paymentDigestFindsFarmingPatternsWithoutBankDetails() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        for (int n = 1; n <= 3; n++) {
            paidDeal(buyer, seller, n);
        }
        bankAccount(seller);
        bankAccount(buyer);

        JsonNode digest = read(mockMvc.perform(as(admin, post("/api/admin/ai/payments/digest")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAvailable").value(false))
                .andExpect(jsonPath("$.text").doesNotExist())
                .andExpect(jsonPath("$.facts.overview.byStatus.SETTLED.count").exists())
                .andExpect(jsonPath("$.facts.queue.withdrawalsWaiting").exists()));
        JsonNode patterns = digest.path("facts").path("patterns");
        assertThat(patterns.path("repeatedBuyerSellerPairs").toString())
                .contains("#" + buyer.id() + ")").contains("#" + seller.id() + ")");
        assertThat(patterns.path("sharedBankAccounts").toString())
                .contains("#" + buyer.id() + ")").contains("#" + seller.id() + ")");
        assertThat(digest.toString()).doesNotContain(SHARED_ACCOUNT).doesNotContain(seller.email());
    }

    @Test
    void onlyAdminsSeeThePaymentDigestAndStudentsSeeNeither() throws Exception {
        TestUser student = registerVerifiedUser("Student");
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);

        mockMvc.perform(as(student, post("/api/admin/ai/payments/digest"))).andExpect(status().isForbidden());
        mockMvc.perform(as(student, post("/api/moderation/ai/cases/digest"))).andExpect(status().isForbidden());
        mockMvc.perform(as(moderator, post("/api/admin/ai/payments/digest"))).andExpect(status().isForbidden());
        mockMvc.perform(as(moderator, post("/api/moderation/ai/cases/digest")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facts.counts.openComplaints").exists())
                .andExpect(jsonPath("$.facts.complaints").isArray())
                .andExpect(jsonPath("$.facts.openReportsByReason").isArray());
    }
}
