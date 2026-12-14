package com.campusflow.review.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** One side asks the moderation team to step in about a review. */
public record ReviewMediationRequest(
        @NotNull Reason reason,
        @NotBlank @Size(min = 10, max = 1000) String message) {

    public enum Reason {
        /** The subject says the review is untrue or unfair. */
        FALSE_REVIEW,
        /** The subject is being asked for money to change the review. */
        EXTORTION,
        /** The other side is harassing them about the review. */
        HARASSMENT,
        OTHER
    }
}
