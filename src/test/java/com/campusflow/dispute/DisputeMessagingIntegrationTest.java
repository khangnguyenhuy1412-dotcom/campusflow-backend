package com.campusflow.dispute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Talking to the moderation team about a deal complaint, and what staff can see to decide it. */
class DisputeMessagingIntegrationTest extends IntegrationTest {

    private record Case(TestUser seller, TestUser buyer, long requestId, long disputeId) {
    }

    /** A completed deal with a chat between the two sides and an open complaint by the buyer. */
    private Case disputedDeal() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 2, "title", "Tai nghe AirPods Pro", "description", "Chính hãng",
                        "itemType", "SALE", "price", 2500000, "condition", "LIKE_NEW"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long conversationId = read(mockMvc.perform(as(buyer, withJson(post("/api/conversations"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        mockMvc.perform(as(buyer, withJson(post("/api/conversations/{id}/messages", conversationId),
                Map.of("content", "Hàng chính hãng không bạn?")))).andExpect(status().isCreated());
        mockMvc.perform(as(seller, withJson(post("/api/conversations/{id}/messages", conversationId),
                Map.of("content", "Chính hãng 100%, bao test")))).andExpect(status().isCreated());
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(seller, post("/api/exchange-requests/{id}/complete", requestId))).andExpect(status().isOk());
        long disputeId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests/{id}/dispute", requestId),
                        Map.of("reason", "COUNTERFEIT", "description", "Tai nghe là hàng nhái, không kết nối được"))))
                .andExpect(status().isCreated())).path("id").asLong();
        return new Case(seller, buyer, requestId, disputeId);
    }

    private JsonNode openAsUser(TestUser user, long disputeId, String message) throws Exception {
        return read(mockMvc.perform(as(user, withJson(post("/api/support/tickets"), Map.of(
                        "subject", "Về khiếu nại #" + disputeId, "message", message, "relatedDisputeId", disputeId))))
                .andExpect(status().isCreated()));
    }

    @Test
    void bothSidesTalkToTheTeamSeparatelyAboutTheComplaint() throws Exception {
        Case c = disputedDeal();
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);

        // The buyer writes twice: the second message joins the same conversation
        JsonNode first = openAsUser(c.buyer(), c.disputeId(), "Mình gửi thêm video mở hộp được không?");
        assertThat(first.path("relatedDisputeId").asLong()).isEqualTo(c.disputeId());
        JsonNode again = openAsUser(c.buyer(), c.disputeId(), "Video đây ạ");
        assertThat(again.path("id").asLong()).isEqualTo(first.path("id").asLong());

        // Staff ask the seller for their side; that is a separate conversation the buyer cannot see
        JsonNode toSeller = read(mockMvc.perform(as(admin, withJson(post("/api/moderation/support-tickets"), Map.of(
                        "userId", c.seller().id(), "subject", "Khiếu nại #" + c.disputeId(),
                        "message", "Bạn có video đóng gói không?", "relatedDisputeId", c.disputeId()))))
                .andExpect(status().isCreated()));
        assertThat(toSeller.path("id").asLong()).isNotEqualTo(first.path("id").asLong());
        mockMvc.perform(as(c.buyer(), get("/api/support/tickets/{id}", toSeller.path("id").asLong())))
                .andExpect(status().isNotFound());

        JsonNode tickets = read(mockMvc.perform(as(admin, get("/api/moderation/disputes/{id}/tickets", c.disputeId())))
                .andExpect(status().isOk()));
        assertThat(tickets).hasSize(2);
        assertThat(tickets.get(0).path("user").path("id").asLong()).isEqualTo(c.buyer().id());
        assertThat(tickets.get(0).path("unreadCount").asLong()).isEqualTo(2);

        // The team sees there are unanswered messages and an open complaint
        mockMvc.perform(as(admin, get("/api/moderation/inbox")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openDisputes").isNumber())
                .andExpect(jsonPath("$.ticketsAwaitingReply").isNumber());
    }

    @Test
    void studentsCanListOnlyTheirOpenConversations() throws Exception {
        TestUser student = registerVerifiedUser("Student");
        long open = read(mockMvc.perform(as(student, withJson(post("/api/support/tickets"),
                Map.of("subject", "Còn mở", "message", "Câu hỏi 1"))))).path("id").asLong();
        long closed = read(mockMvc.perform(as(student, withJson(post("/api/support/tickets"),
                Map.of("subject", "Đã xong", "message", "Câu hỏi 2"))))).path("id").asLong();
        mockMvc.perform(as(student, post("/api/support/tickets/{id}/close", closed))).andExpect(status().isOk());

        JsonNode onlyOpen = read(mockMvc.perform(as(student, get("/api/support/tickets").param("status", "OPEN"))));
        assertThat(onlyOpen.path("content")).hasSize(1);
        assertThat(onlyOpen.path("content").get(0).path("id").asLong()).isEqualTo(open);
        assertThat(read(mockMvc.perform(as(student, get("/api/support/tickets")))).path("content")).hasSize(2);
    }

    @Test
    void outsidersCannotAttachTheirTicketToSomeoneElsesComplaint() throws Exception {
        Case c = disputedDeal();
        TestUser stranger = registerVerifiedUser("Stranger");
        mockMvc.perform(as(stranger, withJson(post("/api/support/tickets"), Map.of(
                        "subject", "Hỏi", "message", "Cho mình xem với", "relatedDisputeId", c.disputeId()))))
                .andExpect(status().isNotFound());

        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        mockMvc.perform(as(admin, withJson(post("/api/moderation/support-tickets"), Map.of(
                        "userId", stranger.id(), "subject", "Khiếu nại", "message", "?", "relatedDisputeId", c.disputeId()))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void staffReadTheDealChatAndEveryLookIsAudited() throws Exception {
        Case c = disputedDeal();
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);

        JsonNode chat = read(mockMvc.perform(as(moderator, get("/api/moderation/disputes/{id}/chat", c.disputeId())))
                .andExpect(status().isOk()));
        assertThat(chat).hasSize(2);
        assertThat(chat.get(0).path("party").asString()).isEqualTo("BUYER");
        assertThat(chat.get(1).path("party").asString()).isEqualTo("SELLER");
        assertThat(chat.get(1).path("content").asString()).isEqualTo("Chính hãng 100%, bao test");

        Integer audited = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'DEAL_CHAT_VIEWED' AND target_id = ? AND actor_id = ?",
                Integer.class, c.disputeId(), moderator.id());
        assertThat(audited).isEqualTo(1);

        // Students cannot use the staff endpoint
        mockMvc.perform(as(c.buyer(), get("/api/moderation/disputes/{id}/chat", c.disputeId())))
                .andExpect(status().isForbidden());
    }
}
