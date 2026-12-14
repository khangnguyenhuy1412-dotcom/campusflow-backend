package com.campusflow.review.dto;

import com.campusflow.review.entity.ReviewMessage;
import java.time.Instant;

public record ReviewMessageResponse(Long id, Long senderId, String senderName, String content, Instant createdAt) {

    public static ReviewMessageResponse from(ReviewMessage message) {
        return new ReviewMessageResponse(message.getId(), message.getSender().getId(), message.getSender().getFullName(),
                message.getContent(), message.getCreatedAt());
    }
}
