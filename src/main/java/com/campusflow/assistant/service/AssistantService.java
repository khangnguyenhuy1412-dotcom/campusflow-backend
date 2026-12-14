package com.campusflow.assistant.service;

import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import com.campusflow.ai.AiUnavailableException;
import com.campusflow.ai.ClaudeGateway;
import com.campusflow.assistant.dto.AssistantDtos.AssistantStatus;
import com.campusflow.assistant.dto.AssistantDtos.ChatReply;
import com.campusflow.assistant.dto.AssistantDtos.ChatRequest;
import com.campusflow.assistant.dto.AssistantDtos.ChatTurn;
import com.campusflow.common.exception.ApiException;
import com.campusflow.item.dto.ItemSummaryResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Trợ lý CampusFlow": Claude (Haiku) answers in a short tool loop. It may only call the read-only
 * tools in {@link AssistantTools}; the backend runs them with the asking student's permissions and
 * hands the results back. The conversation is kept by the web app and sent with every question,
 * so nothing is stored here.
 */
@Service
public class AssistantService {

    static final int MAX_TOOL_ROUNDS = 4;
    static final long MAX_ANSWER_TOKENS = 1500;
    private static final Pattern ITEM_REFERENCE = Pattern.compile("#(\\d{1,10})");
    private static final String GAVE_UP = "Mình chưa tìm được câu trả lời phù hợp. Bạn thử hỏi cụ thể hơn, hoặc nhắn ban quản trị nhé.";

    private final ObjectProvider<ClaudeGateway> gateway;
    private final AssistantTools tools;
    private final JsonMapper jsonMapper;

    public AssistantService(ObjectProvider<ClaudeGateway> gateway, AssistantTools tools, JsonMapper jsonMapper) {
        this.gateway = gateway;
        this.tools = tools;
        this.jsonMapper = jsonMapper;
    }

    public AssistantStatus status() {
        return new AssistantStatus(gateway.getIfAvailable() != null);
    }

    public ChatReply chat(Long userId, ChatRequest request) {
        ClaudeGateway claude = gateway.getIfAvailable();
        if (claude == null) {
            throw new AiUnavailableException("The AI assistant is turned off on this server");
        }
        List<ChatTurn> turns = request.messages();
        requireAlternatingTurns(turns);

        MessageCreateParams.Builder conversation = claude.chatRequest(AssistantPrompts.CHAT_SYSTEM, MAX_ANSWER_TOKENS);
        tools.definitions().forEach(conversation::addTool);
        for (int i = 0; i < turns.size(); i++) {
            ChatTurn turn = turns.get(i);
            boolean last = i == turns.size() - 1;
            if ("user".equals(turn.role())) {
                String text = turn.content();
                if (last && request.contextExchangeId() != null) {
                    text = "(Mình đang xem giao dịch #" + request.contextExchangeId() + " của mình)\n" + text;
                } else if (last && request.contextItemId() != null) {
                    text = "(Mình đang xem tin #" + request.contextItemId() + ")\n" + text;
                }
                conversation.addUserMessage(text);
            } else {
                conversation.addAssistantMessage(turn.content());
            }
        }

        Map<Long, ItemSummaryResponse> listings = new LinkedHashMap<>();
        boolean staffSuggested = false;
        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            Message response = claude.send(conversation.build());
            List<ToolUseBlock> calls = response.content().stream().flatMap(block -> block.toolUse().stream()).toList();
            boolean wantsTools = response.stopReason().filter(StopReason.TOOL_USE::equals).isPresent() && !calls.isEmpty();
            if (!wantsTools || round == MAX_TOOL_ROUNDS) {
                String text = ClaudeGateway.textOf(response);
                return new ChatReply(text.isEmpty() ? GAVE_UP : text, mentioned(text, listings), staffSuggested);
            }
            conversation.addMessage(response);
            List<ContentBlockParam> results = new ArrayList<>();
            for (ToolUseBlock call : calls) {
                @SuppressWarnings("unchecked")
                Map<String, Object> input = call._input().convert(Map.class);
                AssistantTools.Outcome outcome = tools.run(userId, call.name(), input == null ? Map.of() : input);
                outcome.items().forEach(item -> listings.putIfAbsent(item.id(), item));
                staffSuggested |= outcome.staffRequested();
                results.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                        .toolUseId(call.id())
                        .content(jsonMapper.writeValueAsString(outcome.data()))
                        .build()));
            }
            conversation.addUserMessageOfContentBlockParams(results);
        }
        return new ChatReply(GAVE_UP, List.of(), staffSuggested);
    }

    /** The listings the answer refers to as #id, in the order they appear, for cards under the answer. */
    static List<ItemSummaryResponse> mentioned(String text, Map<Long, ItemSummaryResponse> listings) {
        Map<Long, ItemSummaryResponse> cards = new LinkedHashMap<>();
        Matcher matcher = ITEM_REFERENCE.matcher(text);
        while (matcher.find()) {
            ItemSummaryResponse item = listings.get(Long.valueOf(matcher.group(1)));
            if (item != null) {
                cards.putIfAbsent(item.id(), item);
            }
        }
        return List.copyOf(cards.values());
    }

    /** The history must start with the student and alternate, ending with the new question. */
    private static void requireAlternatingTurns(List<ChatTurn> turns) {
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
