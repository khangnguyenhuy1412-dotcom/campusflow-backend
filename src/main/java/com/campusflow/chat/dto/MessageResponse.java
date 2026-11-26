package com.campusflow.chat.dto;

import com.campusflow.chat.entity.Message;
import com.campusflow.storage.AttachmentType;
import java.time.Instant;
import java.util.List;

/** {@code content} may be empty when the message is only a photo or video. */
public record MessageResponse(
        Long id,
        Long conversationId,
        Long senderId,
        String content,
        String attachmentUrl,
        AttachmentType attachmentType,
        Instant createdAt,
        /** Scam patterns found in the text (see ChatSafety); shown to the reader as a warning. */
        List<String> warnings) {

    public static MessageResponse from(Message message, List<String> warnings) {
        return new MessageResponse(
                message.getId(),
                message.getConversation().getId(),
                message.getSender().getId(),
                message.getContent(),
                message.getAttachmentUrl(),
                message.getAttachmentType(),
                message.getCreatedAt(),
                warnings);
    }
}
