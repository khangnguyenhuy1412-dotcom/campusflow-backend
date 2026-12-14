package com.campusflow.review.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ReviewMessageRequest(@NotBlank @Size(max = 1000) String content) {
}
