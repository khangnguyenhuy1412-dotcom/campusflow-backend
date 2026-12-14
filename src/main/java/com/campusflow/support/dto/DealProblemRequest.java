package com.campusflow.support.dto;

import com.campusflow.support.entity.DealProblemReason;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Photos are added afterwards as attachments of the returned ticket. */
public record DealProblemRequest(
        @NotNull DealProblemReason reason,
        @NotBlank @Size(min = 10, max = 2000) String message) {
}
