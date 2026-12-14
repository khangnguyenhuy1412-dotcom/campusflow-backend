package com.campusflow.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.assistant.dto.AssistantDtos.MessageDraft;
import com.campusflow.assistant.service.StaffAssistantTools;
import com.campusflow.assistant.service.StaffAssistantTools.Context;
import com.campusflow.assistant.service.StaffAssistantTools.Outcome;
import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The staff assistant reads what moderators may already see, never contact details, never the chat
 * of a deal nobody raised, never a deal the moderator took part in, and only prepares messages.
 */
class StaffAssistantIntegrationTest extends IntegrationTest {

    private static final Context NO_CONTEXT = new Context(null, null, null, null);

    @Autowired
    private StaffAssistantTools tools;

    private record Deal(TestUser seller, TestUser buyer, long exchangeId) {
    }

    private Deal agreedDealWithChat() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of("categoryId", 2,
                "title", "Máy tính Casio fx-580", "description", "Còn tốt", "itemType", "SALE", "price", 300000,
                "condition", "USED")))).andExpect(status().isCreated())).path("id").asLong();
        long conversationId = read(mockMvc.perform(as(buyer, withJson(post("/api/conversations"), Map.of("itemId", itemId))))
                .andExpect(status().is2xxSuccessful())).path("id").asLong();
        mockMvc.perform(as(buyer, withJson(post("/api/conversations/{id}/messages", conversationId),
                Map.of("content", "Hẹn 5h chiều ở thư viện nhé")))).andExpect(status().isCreated());
        long exchangeId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", exchangeId))).andExpect(status().isOk());
        return new Deal(seller, buyer, exchangeId);
    }

    private long reportProblem(Deal deal) throws Exception {
        return read(mockMvc.perform(as(deal.buyer(), withJson(post("/api/exchange-requests/{id}/problems", deal.exchangeId()),
                Map.of("reason", "BAD_FAITH", "message", "Người bán chốt rồi không đến điểm hẹn"))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Outcome outcome) {
        return (Map<String, Object>) outcome.data();
    }

    @Test
    void theDealChatIsReadableOnlyOnceSomeoneRaisedTheDealAndEveryReadIsAudited() throws Exception {
        Deal deal = agreedDealWithChat();
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);

        assertThat(data(tools.run(moderator.id(), NO_CONTEXT, "get_deal_chat", Map.of("exchangeId", deal.exchangeId()))))
                .containsKey("error");

        reportProblem(deal);
        Map<String, Object> chat = data(tools.run(moderator.id(), NO_CONTEXT, "get_deal_chat", Map.of("exchangeId", deal.exchangeId())));
        assertThat(chat.get("chat").toString()).contains("Người mua: Hẹn 5h chiều ở thư viện nhé");
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from audit_logs
                where action = 'DEAL_CHAT_VIEWED' and target_type = 'EXCHANGE_REQUEST' and target_id = ? and actor_id = ?
                """, Integer.class, deal.exchangeId(), moderator.id())).isEqualTo(1);
    }

    @Test
    void dealsAndRecordsHaveTheFactsButNoContactDetails() throws Exception {
        Deal deal = agreedDealWithChat();
        reportProblem(deal);
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);

        Map<String, Object> dealData = data(tools.run(moderator.id(), NO_CONTEXT, "get_deal", Map.of("exchangeId", deal.exchangeId())));
        assertThat(dealData).containsKeys("status", "timeline", "payments", "conversations");
        assertThat(dealData.toString()).doesNotContain(deal.buyer().email()).doesNotContain(deal.seller().email());

        Map<String, Object> record = data(tools.run(moderator.id(), NO_CONTEXT, "get_user_record", Map.of("userId", deal.seller().id())));
        assertThat(record).containsKeys("completedDeals", "strikesLast30Days", "strikeHistory", "reportsAgainstThem",
                "complaintsLostAsSeller", "banned");
        assertThat(record.toString()).doesNotContain(deal.seller().email());

        Map<String, Object> found = data(tools.run(moderator.id(), NO_CONTEXT, "find_user", Map.of("query", deal.seller().email())));
        assertThat(found.get("count")).isEqualTo(1);
        assertThat(found.toString()).contains("userId=" + deal.seller().id()).contains("staff=false").doesNotContain(deal.seller().email());
    }

    @Test
    void moderatorsCannotLookIntoDealsTheyTookPartIn() throws Exception {
        Deal deal = agreedDealWithChat();
        reportProblem(deal);
        TestUser sellerModerator = withRole(deal.seller(), Role.MODERATOR);

        for (String tool : List.of("get_deal", "get_deal_chat", "get_evidence")) {
            assertThat(data(tools.run(sellerModerator.id(), NO_CONTEXT, tool, Map.of("exchangeId", deal.exchangeId())))
                    .get("error").toString()).contains("part of this deal");
        }
    }

    @Test
    void draftsGoToTheOpenConversationAboutTheCaseAndAreNeverSent() throws Exception {
        Deal deal = agreedDealWithChat();
        long buyerTicket = reportProblem(deal);
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        Context context = new Context(deal.exchangeId(), null, null, null);
        Integer messagesBefore = jdbcTemplate.queryForObject("select count(*) from support_messages", Integer.class);

        MessageDraft toBuyer = tools.run(moderator.id(), context, "draft_message",
                Map.of("userId", deal.buyer().id(), "text", "Bạn gửi thêm ảnh chụp tin nhắn hẹn gặp trong 48 giờ nhé.")).draft();
        assertThat(toBuyer.ticketId()).isEqualTo(buyerTicket);

        // The seller has no conversation about this deal yet: the moderator would open a new one
        MessageDraft toSeller = tools.run(moderator.id(), context, "draft_message",
                Map.of("userId", deal.seller().id(), "text", "Bạn cho ban quản trị biết vì sao không đến điểm hẹn nhé.")).draft();
        assertThat(toSeller.ticketId()).isNull();
        assertThat(toSeller.subject()).isNotBlank();

        // Someone else's conversation cannot be used
        Outcome wrongTicket = tools.run(moderator.id(), context, "draft_message",
                Map.of("userId", deal.seller().id(), "ticketId", buyerTicket, "text", "Xin chào"));
        assertThat(wrongTicket.draft()).isNull();
        assertThat(data(wrongTicket)).containsKey("error");

        assertThat(jdbcTemplate.queryForObject("select count(*) from support_messages", Integer.class)).isEqualTo(messagesBefore);
    }

    @Test
    void theEndpointIsForStaffAndSaysWhenAiIsOff() throws Exception {
        Map<String, Object> question = Map.of("messages", List.of(Map.of("role", "user", "content", "Hôm nay còn gì chờ xử lý?")));
        TestUser student = registerVerifiedUser("Student");
        mockMvc.perform(as(student, withJson(post("/api/moderation/assistant/chat"), question)))
                .andExpect(status().isForbidden());

        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        mockMvc.perform(as(moderator, withJson(post("/api/moderation/assistant/chat"), question)))
                .andExpect(status().isServiceUnavailable());
    }
}
