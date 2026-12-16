package com.campusflow.trust.dto;

import com.campusflow.trust.entity.StaffNote;
import java.time.Instant;

public record StaffNoteResponse(Long id, String content, Long authorId, String authorName, Instant createdAt) {

    public static StaffNoteResponse from(StaffNote note) {
        return new StaffNoteResponse(note.getId(), note.getContent(), note.getAuthor().getId(),
                note.getAuthor().getFullName(), note.getCreatedAt());
    }
}
