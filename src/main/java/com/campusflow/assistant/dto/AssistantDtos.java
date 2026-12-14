package com.campusflow.assistant.dto;

import com.campusflow.item.dto.ItemSummaryResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Requests and responses of the chat assistant ("Trợ lý CampusFlow") and the staff AI helpers. */
public final class AssistantDtos {

    private AssistantDtos() {
    }

    /** One earlier turn of the conversation; the web app keeps the history and sends it back. */
    public record ChatTurn(
            @NotBlank @Pattern(regexp = "user|assistant") String role,
            @NotBlank @Size(max = 2000) String content) {
    }

    /**
     * @param messages      the conversation so far, oldest first, ending with the user's new question
     * @param contextItemId the listing the user is looking at, so "is this seller trustworthy?" works
     */
    public record ChatRequest(
            @NotEmpty @Size(max = 20) List<@Valid ChatTurn> messages,
            Long contextItemId,
            Long contextExchangeId) {
    }

    /**
     * @param reply        the answer, in Vietnamese; listings are referred to as #id
     * @param items        the listings the answer mentions, for clickable cards
     * @param suggestStaff the assistant thinks a person from the moderation team should take over
     */
    public record ChatReply(String reply, List<ItemSummaryResponse> items, boolean suggestStaff) {
    }

    public record AssistantStatus(boolean enabled) {
    }

    /** AI text for staff (a complaint summary or a reply draft); staff always decide and edit. */
    public record StaffAiText(String text) {
    }

    /** One earlier turn of a staff assistant conversation; answers can be longer than the student assistant's. */
    public record StaffChatTurn(
            @NotBlank @Pattern(regexp = "user|assistant") String role,
            @NotBlank @Size(max = 8000) String content) {
    }

    /**
     * A question to the staff assistant. The context fields say what the moderator has open, so
     * "is the seller trustworthy?" or "ask them for more evidence" need no ids.
     */
    public record StaffChatRequest(
            @NotEmpty @Size(max = 20) List<@Valid StaffChatTurn> messages,
            Long contextExchangeId,
            Long contextDisputeId,
            Long contextTicketId,
            Long contextUserId) {
    }

    /**
     * A message the assistant prepared for a moderator to check, edit and send. It is never sent by itself.
     *
     * @param ticketId  the open conversation to post it in; null means a new conversation with the user
     * @param userId    who it is for
     * @param disputeId the complaint a new conversation is about, if any
     * @param subject   the subject of a new conversation
     */
    public record MessageDraft(Long ticketId, Long userId, String userName, Long disputeId, String subject, String text) {
    }

    /** @param drafts messages the moderator may send after reviewing them */
    public record StaffChatReply(String reply, List<MessageDraft> drafts) {
    }
}
