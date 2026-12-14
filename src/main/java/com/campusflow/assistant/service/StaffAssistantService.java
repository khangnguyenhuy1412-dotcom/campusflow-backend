package com.campusflow.assistant.service;

import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import com.campusflow.ai.AiUnavailableException;
import com.campusflow.ai.ClaudeGateway;
import com.campusflow.assistant.dto.AssistantDtos.MessageDraft;
import com.campusflow.assistant.dto.AssistantDtos.StaffChatReply;
import com.campusflow.assistant.dto.AssistantDtos.StaffChatRequest;
import com.campusflow.assistant.dto.AssistantDtos.StaffChatTurn;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.service.DisputeService;
import com.campusflow.support.dto.TicketResponse;
import com.campusflow.support.service.SupportService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Trợ lý quản trị": the moderation team asks about users and cases in plain Vietnamese. Claude
 * answers in a tool loop over the read-only {@link StaffAssistantTools}, run with the moderator's
 * own id (so the own-deal rule and chat-read auditing apply). Message drafts come back for the
 * moderator to review and send; the assistant itself never changes or sends anything.
 */
@Service
public class StaffAssistantService {

    static final int MAX_TOOL_ROUNDS = 6;
    static final long MAX_ANSWER_TOKENS = 2500;
    private static final String GAVE_UP = "Mình chưa tổng hợp được câu trả lời. Bạn thử hỏi cụ thể hơn (kèm mã người dùng hoặc giao dịch) nhé.";

    private final ObjectProvider<ClaudeGateway> gateway;
    private final StaffAssistantTools tools;
    private final DisputeService disputeService;
    private final SupportService supportService;
    private final JsonMapper jsonMapper;

    public StaffAssistantService(ObjectProvider<ClaudeGateway> gateway, StaffAssistantTools tools, DisputeService disputeService,
            SupportService supportService, JsonMapper jsonMapper) {
        this.gateway = gateway;
        this.tools = tools;
        this.disputeService = disputeService;
        this.supportService = supportService;
        this.jsonMapper = jsonMapper;
    }

    public StaffChatReply chat(Long staffId, StaffChatRequest request) {
        ClaudeGateway claude = gateway.getIfAvailable();
        if (claude == null) {
            throw new AiUnavailableException("AI help is turned off on this server");
        }
        List<StaffChatTurn> turns = request.messages();
        requireAlternatingTurns(turns);
        StaffAssistantTools.Context context = contextOf(request);

        MessageCreateParams.Builder conversation = claude.chatRequest(AssistantPrompts.STAFF_CHAT_SYSTEM, MAX_ANSWER_TOKENS);
        tools.definitions().forEach(conversation::addTool);
        for (int i = 0; i < turns.size(); i++) {
            StaffChatTurn turn = turns.get(i);
            if ("user".equals(turn.role())) {
                boolean last = i == turns.size() - 1;
                conversation.addUserMessage(last ? describe(context) + turn.content() : turn.content());
            } else {
                conversation.addAssistantMessage(turn.content());
            }
        }

        Map<Long, MessageDraft> drafts = new LinkedHashMap<>();
        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            Message response = claude.send(conversation.build());
            List<ToolUseBlock> calls = response.content().stream().flatMap(block -> block.toolUse().stream()).toList();
            boolean wantsTools = response.stopReason().filter(StopReason.TOOL_USE::equals).isPresent() && !calls.isEmpty();
            if (!wantsTools || round == MAX_TOOL_ROUNDS) {
                String text = ClaudeGateway.textOf(response);
                return new StaffChatReply(text.isEmpty() ? GAVE_UP : text, List.copyOf(drafts.values()));
            }
            conversation.addMessage(response);
            List<ContentBlockParam> results = new ArrayList<>();
            for (ToolUseBlock call : calls) {
                @SuppressWarnings("unchecked")
                Map<String, Object> input = call._input().convert(Map.class);
                StaffAssistantTools.Outcome outcome = tools.run(staffId, context, call.name(), input == null ? Map.of() : input);
                if (outcome.draft() != null) {
                    drafts.put(outcome.draft().userId(), outcome.draft()); // the latest draft per person wins
                }
                results.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                        .toolUseId(call.id())
                        .content(jsonMapper.writeValueAsString(outcome.data()))
                        .build()));
            }
            conversation.addUserMessageOfContentBlockParams(results);
        }
        return new StaffChatReply(GAVE_UP, List.copyOf(drafts.values()));
    }

    /** Fills in the deal and complaint behind what the moderator has open, so tools and the model know the case. */
    private StaffAssistantTools.Context contextOf(StaffChatRequest request) {
        Long exchangeId = request.contextExchangeId();
        Long disputeId = request.contextDisputeId();
        if (request.contextTicketId() != null) {
            TicketResponse ticket = supportService.getForStaff(request.contextTicketId());
            exchangeId = exchangeId != null ? exchangeId : ticket.relatedExchangeId();
            disputeId = disputeId != null ? disputeId : ticket.relatedDisputeId();
        }
        if (disputeId != null && exchangeId == null) {
            exchangeId = disputeService.getForStaff(disputeId).exchangeRequestId();
        }
        return new StaffAssistantTools.Context(exchangeId, disputeId, request.contextTicketId(), request.contextUserId());
    }

    private static String describe(StaffAssistantTools.Context context) {
        List<String> parts = new ArrayList<>();
        if (context.exchangeId() != null) {
            parts.add("giao dịch #" + context.exchangeId());
        }
        if (context.disputeId() != null) {
            parts.add("khiếu nại #" + context.disputeId());
        }
        if (context.ticketId() != null) {
            parts.add("hội thoại #" + context.ticketId());
        }
        if (context.userId() != null) {
            parts.add("người dùng #" + context.userId());
        }
        return parts.isEmpty() ? "" : "(Mình đang mở " + String.join(", ", parts) + ")\n";
    }

    /** The history must start with the moderator and alternate, ending with the new question. */
    private static void requireAlternatingTurns(List<StaffChatTurn> turns) {
        for (int i = 0; i < turns.size(); i++) {
            String expected = i % 2 == 0 ? "user" : "assistant";
            if (!expected.equals(turns.get(i).role())) {
                throw ApiException.badRequest("Messages must alternate, starting and ending with the user");
            }
        }
        if (turns.size() % 2 == 0) {
            throw ApiException.badRequest("The last message must be the user's question");
        }
    }
}
