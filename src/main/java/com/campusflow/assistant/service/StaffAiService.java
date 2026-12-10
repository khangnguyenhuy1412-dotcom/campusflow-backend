package com.campusflow.assistant.service;

import com.campusflow.ai.AiUnavailableException;
import com.campusflow.ai.ClaudeGateway;
import com.campusflow.assistant.dto.AssistantDtos.StaffAiText;
import com.campusflow.dispute.dto.DisputeDtos.DealChatMessage;
import com.campusflow.dispute.dto.DisputeDtos.DisputeResponse;
import com.campusflow.dispute.dto.DisputeDtos.EvidenceResponse;
import com.campusflow.dispute.service.DisputeService;
import com.campusflow.support.dto.SupportMessageResponse;
import com.campusflow.support.dto.TicketResponse;
import com.campusflow.support.service.SupportService;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * AI help for the moderation team: a neutral summary of a complaint and a draft reply in a support
 * conversation. The AI never decides or sends anything; staff read, edit and act themselves.
 */
@Service
public class StaffAiService {

    private static final int MAX_CHAT_LINES = 200;
    private static final int MAX_SUPPORT_MESSAGES = 30;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final ObjectProvider<ClaudeGateway> gateway;
    private final DisputeService disputeService;
    private final SupportService supportService;

    public StaffAiService(ObjectProvider<ClaudeGateway> gateway, DisputeService disputeService, SupportService supportService) {
        this.gateway = gateway;
        this.disputeService = disputeService;
        this.supportService = supportService;
    }

    /** Reads the complaint, its evidence and the deal chat (the chat read is audited like a manual look). */
    public StaffAiText summarizeDispute(Long staffId, Long disputeId) {
        ClaudeGateway claude = requireGateway();
        DisputeResponse dispute = disputeService.getForStaff(disputeId);
        List<DealChatMessage> chat = disputeService.dealChat(staffId, disputeId);

        StringBuilder material = new StringBuilder();
        material.append("<complaint>\nMón: ").append(dispute.item().title())
                .append("\nLý do: ").append(dispute.reason())
                .append("\nNgười mua (").append(dispute.buyer().fullName()).append(") viết: ").append(dispute.description())
                .append("\nNgười bán (").append(dispute.seller().fullName()).append(") phản hồi: ")
                .append(dispute.sellerResponse() == null ? "(chưa phản hồi)" : dispute.sellerResponse())
                .append("\nMở khiếu nại lúc: ").append(TIME.format(dispute.createdAt()))
                .append("\n</complaint>\n<evidence>\n");
        if (dispute.evidence().isEmpty()) {
            material.append("(không có)\n");
        }
        for (EvidenceResponse file : dispute.evidence()) {
            material.append("- ").append(file.party()).append(", ").append(file.type()).append(", ")
                    .append(TIME.format(file.createdAt()))
                    .append(Boolean.TRUE.equals(file.beforeDispute()) ? " (trước khi khiếu nại)" : " (sau khi khiếu nại)")
                    .append(file.caption() == null || file.caption().isBlank() ? "" : ": " + file.caption()).append('\n');
        }
        material.append("</evidence>\n<deal_chat>\n");
        if (chat.isEmpty()) {
            material.append("(hai bên không nhắn tin trên CampusFlow)\n");
        }
        chat.stream().skip(Math.max(0, chat.size() - MAX_CHAT_LINES)).forEach(line -> material
                .append('[').append(TIME.format(line.createdAt())).append("] ")
                .append("BUYER".equals(line.party()) ? "Người mua" : "Người bán").append(": ")
                .append(line.content() == null || line.content().isBlank() ? "(ảnh/video)" : line.content()).append('\n'));
        material.append("</deal_chat>");
        return new StaffAiText(claude.complete(AssistantPrompts.DISPUTE_SUMMARY_SYSTEM, material.toString(), 1500));
    }

    /** A draft answer to the latest messages of a support conversation, for staff to edit and send. */
    public StaffAiText draftSupportReply(Long ticketId) {
        ClaudeGateway claude = requireGateway();
        TicketResponse ticket = supportService.getForStaff(ticketId);
        List<SupportMessageResponse> newestFirst = supportService.messagesForStaff(ticketId, null, MAX_SUPPORT_MESSAGES);
        List<SupportMessageResponse> messages = new ArrayList<>(newestFirst);
        java.util.Collections.reverse(messages);
        StringBuilder transcript = new StringBuilder("<conversation subject=\"").append(ticket.subject()).append("\">\n");
        for (SupportMessageResponse message : messages) {
            transcript.append(message.fromStaff() ? "Ban quản trị: " : "Sinh viên: ")
                    .append(message.content() == null || message.content().isBlank() ? "(ảnh/video)" : message.content())
                    .append('\n');
        }
        transcript.append("</conversation>\nViết câu trả lời tiếp theo của ban quản trị.");
        return new StaffAiText(claude.complete(AssistantPrompts.SUPPORT_DRAFT_SYSTEM, transcript.toString(), 800));
    }

    private ClaudeGateway requireGateway() {
        ClaudeGateway claude = gateway.getIfAvailable();
        if (claude == null) {
            throw new AiUnavailableException("AI help is turned off on this server");
        }
        return claude;
    }
}
