package com.campusflow.moderation.dto;

import com.campusflow.moderation.entity.BannedKeyword;
import com.campusflow.moderation.entity.KeywordAction;
import com.campusflow.moderation.entity.ReportReason;
import java.time.Instant;

public record BannedKeywordResponse(Long id, String phrase, KeywordAction action, ReportReason reason, Instant createdAt) {

    public static BannedKeywordResponse from(BannedKeyword keyword) {
        return new BannedKeywordResponse(keyword.getId(), keyword.getPhrase(), keyword.getAction(), keyword.getReason(),
                keyword.getCreatedAt());
    }
}
