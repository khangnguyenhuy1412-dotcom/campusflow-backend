package com.campusflow.assistant.service;

import static com.campusflow.assistant.service.AssistantTools.longArg;
import static com.campusflow.assistant.service.AssistantTools.tool;
import static com.campusflow.assistant.service.AssistantTools.truncate;

import com.anthropic.models.messages.Tool;
import com.campusflow.admin.dto.AdminUserResponse;
import com.campusflow.admin.service.AdminUserService;
import com.campusflow.assistant.dto.AssistantDtos.MessageDraft;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.dto.DisputeDtos.DealChatMessage;
import com.campusflow.dispute.dto.DisputeDtos.DisputeResponse;
import com.campusflow.dispute.dto.DisputeDtos.EvidenceResponse;
import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.dispute.service.DisputeService;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.support.dto.StaffDealResponse;
import com.campusflow.support.dto.SupportMessageResponse;
import com.campusflow.support.dto.TicketResponse;
import com.campusflow.support.entity.TicketStatus;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.support.service.SupportService;
import com.campusflow.trust.dto.StrikeResponse;
import com.campusflow.trust.dto.TrustSummary;
import com.campusflow.trust.service.TrustService;
import com.campusflow.user.entity.Role;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * What the staff assistant may do: read what a moderator could already open in the admin pages,
 * through the same services, and prepare messages for the moderator to send. Nothing here changes
 * data or sends anything. Emails, phone numbers, addresses and bank accounts are left out, so they
 * never reach the AI provider. Reading a deal's private chat is audited like a manual look.
 */
@Service
@RequiredArgsConstructor
public class StaffAssistantTools {

    static final int MAX_USERS = 5;
    static final int MAX_CHAT_LINES = 150;
    static final int MAX_CONVERSATION_MESSAGES = 30;
    static final int MAX_QUEUE = 8;
    static final int MAX_DRAFT_CHARS = 2000;
    private static final int TEXT_CHARS = 600;
    private static final String DEFAULT_SUBJECT = "Ban quản trị cần thêm thông tin";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final AdminUserService adminUserService;
    private final TrustService trustService;
    private final ReportRepository reportRepository;
    private final DisputeRepository disputeRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final SupportTicketRepository ticketRepository;
    private final SupportService supportService;
    private final DisputeService disputeService;

    /** What the moderator has open, so tools can fill in ids the question leaves out. */
    public record Context(Long exchangeId, Long disputeId, Long ticketId, Long userId) {
    }

    /** One tool call's result for the model, plus a message draft for the moderator when one was prepared. */
    public record Outcome(Object data, MessageDraft draft) {

        static Outcome of(Object data) {
            return new Outcome(data, null);
        }
    }

    public List<Tool> definitions() {
        return List.of(
                tool("find_user", "Find users by part of their name or email. Returns at most %d, with their user id."
                                .formatted(MAX_USERS),
                        Map.of("query", Map.of("type", "string", "maxLength", 100)), List.of("query")),
                tool("get_user_record", """
                        Everything staff know about how reliable a user is: account status and age, rating, completed deals,
                        strikes (bailing on deals, staff warnings, trading blocks) and pardons, reports against them and
                        complaints they lost or opened.""",
                        Map.of("userId", Map.of("type", "integer")), List.of("userId")),
                tool("get_deal", """
                        One deal (exchange request): item, price, delivery, timeline, every payment with its refund or payout,
                        the support conversations about it (ticket ids, who, problem category) and its complaint id if any.""",
                        Map.of("exchangeId", Map.of("type", "integer")), List.of("exchangeId")),
                tool("get_deal_chat", """
                        The private buyer-seller chat of a deal that was complained about or reported. Every read is audited,
                        so only use it when the question needs what the two sides said to each other.""",
                        Map.of("exchangeId", Map.of("type", "integer")), List.of("exchangeId")),
                tool("get_evidence", "Photos and videos both sides attached to a deal: who, when, caption, before or after the complaint.",
                        Map.of("exchangeId", Map.of("type", "integer")), List.of("exchangeId")),
                tool("get_complaint", "A complaint (dispute) by id: reason, what the buyer wrote, the seller's answer, status, deal id.",
                        Map.of("disputeId", Map.of("type", "integer")), List.of("disputeId")),
                tool("get_conversation", "A support conversation (ticket) with its latest %d messages."
                                .formatted(MAX_CONVERSATION_MESSAGES),
                        Map.of("ticketId", Map.of("type", "integer")), List.of("ticketId")),
                tool("list_open_cases", """
                        What is waiting for the moderation team: counts of open reports, complaints and unanswered
                        conversations, plus the oldest open complaints and conversations.""",
                        Map.of(), List.of()),
                tool("draft_message", """
                        Prepare a message to one user (e.g. asking for more evidence) for the moderator to review, edit and send.
                        It is NOT sent. Uses the user's open conversation about the current case when there is one; pass
                        ticketId to choose another open conversation of that user.""",
                        Map.of(
                                "userId", Map.of("type", "integer"),
                                "text", Map.of("type", "string", "maxLength", MAX_DRAFT_CHARS,
                                        "description", "The message in Vietnamese, signed as Ban quản trị CampusFlow"),
                                "ticketId", Map.of("type", "integer"),
                                "subject", Map.of("type", "string", "maxLength", 200,
                                        "description", "Subject if a new conversation has to be opened")),
                        List.of("userId", "text")));
    }

    /** Runs one tool call for a moderator; bad input and refusals go back to the model as an error. */
    public Outcome run(Long staffId, Context context, String name, Map<String, Object> input) {
        try {
            return switch (name) {
                case "find_user" -> Outcome.of(findUsers(input));
                case "get_user_record" -> Outcome.of(userRecord(longArg(input, "userId")));
                case "get_deal" -> Outcome.of(deal(staffId, longArg(input, "exchangeId")));
                case "get_deal_chat" -> Outcome.of(dealChat(staffId, longArg(input, "exchangeId")));
                case "get_evidence" -> Outcome.of(evidence(staffId, longArg(input, "exchangeId")));
                case "get_complaint" -> Outcome.of(complaint(staffId, longArg(input, "disputeId")));
                case "get_conversation" -> Outcome.of(conversation(longArg(input, "ticketId")));
                case "list_open_cases" -> Outcome.of(openCases());
                case "draft_message" -> draft(staffId, context, input);
                default -> Outcome.of(Map.of("error", "Unknown tool " + name));
            };
        } catch (ApiException | IllegalArgumentException e) {
            return Outcome.of(Map.of("error", e.getMessage()));
        }
    }

    private Map<String, Object> findUsers(Map<String, Object> input) {
        String query = input.get("query") instanceof String text ? text.strip() : "";
        if (query.isEmpty()) {
            throw new IllegalArgumentException("query must not be empty");
        }
        List<Map<String, Object>> users = adminUserService.search(truncate(query, 100), null, 0, MAX_USERS).content().stream()
                .map(user -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("userId", user.id());
                    row.put("name", user.fullName());
                    row.put("university", user.university());
                    row.put("banned", !user.active());
                    row.put("staff", user.roles().contains(Role.ADMIN) || user.roles().contains(Role.MODERATOR));
                    row.put("joinedAt", time(user.createdAt()));
                    return row;
                })
                .toList();
        return Map.of("count", users.size(), "users", users);
    }

    /** The user's trading and moderation record (no contact or bank details), for the staff AI notes. */
    public Map<String, Object> userRecordFacts(Long userId) {
        return userRecord(userId);
    }

    private Map<String, Object> userRecord(Long userId) {
        AdminUserResponse user = adminUserService.get(userId);
        TrustSummary trust = trustService.summary(userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", user.id());
        data.put("name", user.fullName());
        data.put("university", user.university());
        data.put("studentEmailVerified", user.verified());
        data.put("roles", user.roles());
        data.put("joinedAt", time(user.createdAt()));
        data.put("banned", !user.active());
        if (!user.active()) {
            data.put("bannedAt", time(user.bannedAt()));
            data.put("banReason", user.banReason());
        }
        data.put("rating", user.reputationScore());
        data.put("reviewCount", user.reviewCount());
        data.put("completedDeals", trust.completedDeals());
        data.put("receiverConfirmedDeals", exchangeRepository.findVerifiedDeals(userId).size());
        data.put("newAccount", trust.newAccount());
        data.put("strikesLast30Days", trust.recentStrikes());
        data.put("cancelledAfterAgreeing", trust.cancelledAfterAccept());
        data.put("staffWarnings", trust.warnings());
        data.put("itemsReturnedLast30Days", trust.recentReturns());
        data.put("itemsReturnedTotal", trust.returns());
        data.put("tradingBlockedUntil", time(trust.tradingBlockedUntil()));
        data.put("strikeHistory", trustService.strikesOf(userId).stream().limit(10).map(StaffAssistantTools::strike).toList());
        data.put("reportsAgainstThem", reportRepository.countByTargetUser_IdAndAutomaticFalse(userId));
        data.put("openReportsAgainstThem", reportRepository.countByTargetUser_IdAndAutomaticFalseAndStatus(userId, ReportStatus.OPEN));
        data.put("recentReports", reportRepository.findTop10ByTargetUser_IdAndAutomaticFalseOrderByIdDesc(userId).stream()
                .map(StaffAssistantTools::report).toList());
        data.put("complaintsLostAsSeller", disputeRepository.countByStatusAndExchangeRequest_Item_Owner_Id(
                DisputeStatus.RESOLVED_FOR_BUYER, userId));
        data.put("complaintsWonAsBuyer", disputeRepository.countByStatusAndExchangeRequest_Requester_Id(
                DisputeStatus.RESOLVED_FOR_BUYER, userId));
        data.put("complaintsRejectedAsBuyer", disputeRepository.countByStatusAndExchangeRequest_Requester_Id(
                DisputeStatus.RESOLVED_FOR_SELLER, userId));
        return data;
    }

    private Map<String, Object> deal(Long staffId, Long exchangeId) {
        StaffDealResponse deal = supportService.dealForStaff(exchangeId);
        requireNotOwnDeal(staffId, deal);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exchangeId", deal.id());
        data.put("status", deal.status());
        data.put("item", Map.of("id", deal.itemId(), "title", deal.itemTitle()));
        data.put("listedPrice", deal.itemPrice());
        data.put("agreedPrice", deal.agreedPrice());
        data.put("delivery", deal.deliveryMethod());
        data.put("buyer", Map.of("userId", deal.buyerId(), "name", deal.buyer().fullName()));
        data.put("seller", Map.of("userId", deal.sellerId(), "name", deal.seller().fullName()));
        Map<String, Object> timeline = new LinkedHashMap<>();
        timeline.put("requested", time(deal.createdAt()));
        timeline.put("accepted", time(deal.acceptedAt()));
        timeline.put("payBy", time(deal.payBy()));
        timeline.put("paid", time(deal.paidAt()));
        timeline.put("shipped", time(deal.shippedAt()));
        timeline.put("carrier", deal.shippingCarrier());
        timeline.put("trackingCode", deal.trackingCode());
        timeline.put("markedDelivered", time(deal.deliveredAt()));
        timeline.put("receiverObjected", deal.receiverObjected());
        timeline.put("receiverConfirmed", deal.receiverConfirmed());
        timeline.put("completed", time(deal.completedAt()));
        data.put("timeline", timeline);
        data.put("payments", deal.payments().stream().map(payment -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("status", payment.status());
            row.put("amount", payment.amount());
            row.put("paidAmount", payment.paidAmount());
            row.put("paidAt", time(payment.paidAt()));
            row.put("refundAmount", payment.refundAmount());
            row.put("refundedAt", time(payment.refundedAt()));
            row.put("paidOutAt", time(payment.payoutAt()));
            row.put("note", payment.note());
            return row;
        }).toList());
        data.put("conversations", deal.tickets().stream().map(ticket -> ticketRow(ticket, deal)).toList());
        data.put("complaintId", disputeRepository.findByExchangeRequestId(exchangeId).map(dispute -> dispute.getId()).orElse(null));
        return data;
    }

    private Map<String, Object> dealChat(Long staffId, Long exchangeId) {
        requireNotOwnDeal(staffId, supportService.dealForStaff(exchangeId));
        List<DealChatMessage> chat = disputeService.dealChatForCase(staffId, exchangeId);
        List<String> lines = chat.stream().skip(Math.max(0, chat.size() - MAX_CHAT_LINES))
                .map(line -> "[" + time(line.createdAt()) + "] " + ("BUYER".equals(line.party()) ? "Người mua" : "Người bán")
                        + ": " + (line.content() == null || line.content().isBlank() ? "(ảnh/video)" : truncate(line.content(), TEXT_CHARS)))
                .toList();
        return Map.of("messages", lines.size(), "chat", lines.isEmpty() ? List.of("(hai bên không nhắn tin trên CampusFlow)") : lines);
    }

    private Map<String, Object> evidence(Long staffId, Long exchangeId) {
        requireNotOwnDeal(staffId, supportService.dealForStaff(exchangeId));
        List<EvidenceResponse> files = disputeService.dealEvidenceForCase(exchangeId);
        return Map.of("count", files.size(), "files", files.stream().map(file -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("side", file.party());
            row.put("uploadedBy", file.uploadedByName());
            row.put("type", file.type());
            row.put("at", time(file.createdAt()));
            row.put("caption", file.caption());
            row.put("beforeComplaint", file.beforeDispute());
            return row;
        }).toList());
    }

    private Map<String, Object> complaint(Long staffId, Long disputeId) {
        DisputeResponse dispute = disputeService.getForStaff(disputeId);
        if (staffId.equals(dispute.buyer().id()) || staffId.equals(dispute.seller().id())) {
            throw ApiException.forbidden("You are part of this deal; another staff member must handle it");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("disputeId", dispute.id());
        data.put("exchangeId", dispute.exchangeRequestId());
        data.put("item", dispute.item().title());
        data.put("buyer", Map.of("userId", dispute.buyer().id(), "name", dispute.buyer().fullName()));
        data.put("seller", Map.of("userId", dispute.seller().id(), "name", dispute.seller().fullName()));
        data.put("reason", dispute.reason());
        data.put("buyerWrote", truncate(dispute.description(), TEXT_CHARS));
        data.put("sellerAnswer", dispute.sellerResponse() == null ? null : truncate(dispute.sellerResponse(), TEXT_CHARS));
        data.put("status", dispute.status());
        data.put("openedAt", time(dispute.createdAt()));
        data.put("resolutionNote", dispute.resolutionNote());
        data.put("evidenceFiles", dispute.evidence().size());
        data.put("conversations", supportService.ticketsForDispute(disputeId).stream().map(ticket -> ticketRow(ticket, null)).toList());
        return data;
    }

    private Map<String, Object> conversation(Long ticketId) {
        TicketResponse ticket = supportService.getForStaff(ticketId);
        List<SupportMessageResponse> messages = new ArrayList<>(supportService.messagesForStaff(ticketId, null, MAX_CONVERSATION_MESSAGES));
        java.util.Collections.reverse(messages);
        Map<String, Object> data = new LinkedHashMap<>(ticketRow(ticket, null));
        data.put("messages", messages.stream()
                .map(message -> "[" + time(message.createdAt()) + "] " + (message.fromStaff() ? "Ban quản trị" : "Người dùng") + ": "
                        + (message.content() == null || message.content().isBlank() ? "(ảnh/video)" : truncate(message.content(), TEXT_CHARS)))
                .toList());
        return data;
    }

    private Map<String, Object> openCases() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("openReports", reportRepository.countByStatus(ReportStatus.OPEN));
        data.put("openComplaints", disputeRepository.countByStatus(DisputeStatus.OPEN));
        data.put("conversationsAwaitingReply", ticketRepository.countAwaitingStaff());
        data.put("oldestOpenComplaints", disputeService.queue(DisputeStatus.OPEN, 0, MAX_QUEUE).content().stream()
                .map(dispute -> Map.of("disputeId", dispute.id(), "exchangeId", dispute.exchangeRequestId(),
                        "item", dispute.item().title(), "openedAt", time(dispute.createdAt())))
                .toList());
        data.put("openConversations", supportService.queue(TicketStatus.OPEN, 0, MAX_QUEUE).content().stream()
                .map(ticket -> ticketRow(ticket, null)).toList());
        return data;
    }

    /**
     * Prepares a message for the moderator. It goes to an open conversation of that user about the case
     * in view when there is one, otherwise the web app opens a new conversation when the moderator sends it.
     */
    private Outcome draft(Long staffId, Context context, Map<String, Object> input) {
        Long userId = longArg(input, "userId");
        String text = input.get("text") instanceof String value ? value.strip() : "";
        if (text.isEmpty()) {
            throw new IllegalArgumentException("text must not be empty");
        }
        if (userId.equals(staffId)) {
            throw new IllegalArgumentException("You cannot write to yourself");
        }
        AdminUserResponse user = adminUserService.get(userId);
        Long ticketId = input.get("ticketId") instanceof Number number ? number.longValue() : null;
        if (ticketId != null) {
            TicketResponse ticket = supportService.getForStaff(ticketId);
            if (!userId.equals(ticket.user().id()) || ticket.status() != TicketStatus.OPEN) {
                throw new IllegalArgumentException("Ticket " + ticketId + " is not an open conversation with user " + userId);
            }
        } else {
            ticketId = openTicketAbout(userId, context);
        }
        Long disputeId = null;
        String subject = null;
        if (ticketId == null) {
            subject = input.get("subject") instanceof String value && !value.isBlank() ? truncate(value.strip(), 200) : DEFAULT_SUBJECT;
            disputeId = context.disputeId();
        }
        MessageDraft draft = new MessageDraft(ticketId, userId, user.fullName(), disputeId, subject, truncate(text, MAX_DRAFT_CHARS));
        return new Outcome(Map.of("prepared", "The moderator now sees this draft to " + user.fullName()
                + (ticketId == null ? " (a new conversation)" : " (conversation #" + ticketId + ")")
                + " and decides whether to send it."), draft);
    }

    private Long openTicketAbout(Long userId, Context context) {
        if (context.ticketId() != null) {
            TicketResponse ticket = supportService.getForStaff(context.ticketId());
            if (userId.equals(ticket.user().id()) && ticket.status() == TicketStatus.OPEN) {
                return ticket.id();
            }
        }
        if (context.disputeId() != null) {
            var ticket = ticketRepository.findFirstByUserIdAndRelatedDisputeIdAndStatusOrderByIdDesc(userId, context.disputeId(), TicketStatus.OPEN);
            if (ticket.isPresent()) {
                return ticket.get().getId();
            }
        }
        if (context.exchangeId() != null) {
            var ticket = ticketRepository.findFirstByUserIdAndRelatedExchangeIdAndStatusOrderByIdDesc(userId, context.exchangeId(), TicketStatus.OPEN);
            if (ticket.isPresent()) {
                return ticket.get().getId();
            }
        }
        return null;
    }

    /** Staff never handle deals they took part in (the same rule as deciding them). */
    private static void requireNotOwnDeal(Long staffId, StaffDealResponse deal) {
        if (staffId.equals(deal.buyerId()) || staffId.equals(deal.sellerId())) {
            throw ApiException.forbidden("You are part of this deal; another staff member must handle it");
        }
    }

    private static Map<String, Object> ticketRow(TicketResponse ticket, StaffDealResponse deal) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ticketId", ticket.id());
        row.put("subject", ticket.subject());
        row.put("status", ticket.status());
        row.put("user", Map.of("userId", ticket.user().id(), "name", ticket.user().fullName()));
        if (deal != null) {
            row.put("side", ticket.user().id().equals(deal.buyerId()) ? "BUYER" : ticket.user().id().equals(deal.sellerId()) ? "SELLER" : "OTHER");
        }
        row.put("problem", ticket.category());
        row.put("exchangeId", ticket.relatedExchangeId());
        row.put("disputeId", ticket.relatedDisputeId());
        row.put("reportId", ticket.relatedReportId());
        row.put("unreadForStaff", ticket.unreadCount());
        row.put("lastMessageAt", time(ticket.lastMessageAt()));
        return row;
    }

    private static Map<String, Object> strike(StrikeResponse strike) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("kind", strike.kind());
        row.put("counts", strike.counts());
        row.put("note", strike.note());
        row.put("exchangeId", strike.exchangeRequestId());
        row.put("at", time(strike.createdAt()));
        row.put("pardoned", strike.pardonedAt() != null);
        return row;
    }

    private static Map<String, Object> report(Report report) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("reportId", report.getId());
        row.put("about", report.getTargetType());
        row.put("reason", report.getReason());
        row.put("details", truncate(report.getDetails(), 200));
        row.put("status", report.getStatus());
        row.put("action", report.getAction());
        row.put("at", time(report.getCreatedAt()));
        return row;
    }

    private static String time(Instant instant) {
        return instant == null ? null : TIME.format(instant);
    }
}
