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
            Long contextItemId) {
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
}
