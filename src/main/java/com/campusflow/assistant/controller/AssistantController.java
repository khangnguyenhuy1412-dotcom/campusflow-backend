package com.campusflow.assistant.controller;

import com.campusflow.assistant.dto.AssistantDtos.AssistantStatus;
import com.campusflow.assistant.dto.AssistantDtos.ChatReply;
import com.campusflow.assistant.dto.AssistantDtos.ChatRequest;
import com.campusflow.assistant.dto.AssistantDtos.StaffAiText;
import com.campusflow.assistant.dto.AssistantDtos.StaffChatReply;
import com.campusflow.assistant.dto.AssistantDtos.StaffChatRequest;
import com.campusflow.assistant.service.AssistantService;
import com.campusflow.assistant.service.StaffAiService;
import com.campusflow.assistant.service.StaffAssistantService;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The chat assistant for students and AI help for staff. Staff endpoints live under
 * /api/moderation/**, which SecurityConfig limits to moderators and admins.
 */
@Tag(name = "AI assistant", description = "Trợ lý CampusFlow (Claude Haiku) and AI help for moderators")
@RestController
@RequiredArgsConstructor
public class AssistantController {

    private final AssistantService assistantService;
    private final StaffAiService staffAiService;
    private final StaffAssistantService staffAssistantService;

    @Operation(summary = "Whether the assistant is available (an API key is configured)")
    @GetMapping("/api/assistant/status")
    public AssistantStatus status() {
        return assistantService.status();
    }

    @Operation(summary = "Ask the assistant: how-to questions, finding listings, seller trust (30 per hour)")
    @RateLimit(policy = RateLimitPolicy.ASSISTANT_CHAT, key = RateLimit.Key.USER)
    @PostMapping("/api/assistant/chat")
    public ChatReply chat(@CurrentUserId Long userId, @Valid @RequestBody ChatRequest request) {
        return assistantService.chat(userId, request);
    }

    @Operation(summary = "Moderators: neutral AI summary of a complaint (reads the deal chat, which is audited)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/disputes/{id}/ai-summary")
    public StaffAiText summarizeDispute(@CurrentUserId Long staffId, @PathVariable Long id) {
        return staffAiService.summarizeDispute(staffId, id);
    }

    @Operation(summary = "Moderators: AI draft of the next reply in a support conversation (staff edit and send it)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/support-tickets/{id}/ai-draft")
    public StaffAiText draftSupportReply(@PathVariable Long id) {
        return staffAiService.draftSupportReply(id);
    }

    @Operation(summary = "Moderators: ask the staff assistant about users and cases; it reads and drafts, never acts")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/assistant/chat")
    public StaffChatReply staffChat(@CurrentUserId Long staffId, @Valid @RequestBody StaffChatRequest request) {
        return staffAssistantService.chat(staffId, request);
    }
}
