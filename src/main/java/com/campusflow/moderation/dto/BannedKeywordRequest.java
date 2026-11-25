package com.campusflow.moderation.dto;

import com.campusflow.moderation.entity.KeywordAction;
import com.campusflow.moderation.entity.ReportReason;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record BannedKeywordRequest(
        @NotBlank @Size(min = 2, max = 100) String phrase,
        @NotNull KeywordAction action,
        @NotNull ReportReason reason) {
}
