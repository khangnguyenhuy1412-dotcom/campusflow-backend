package com.campusflow.trust.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record StaffNoteRequest(@NotBlank @Size(min = 3, max = 1000) String content) {
}
