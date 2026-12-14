package com.campusflow.review.dto;

import com.campusflow.review.entity.LowRatingReason;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A new review, or the new version of one. For 1-2 stars a reason and an explanation of at least
 * {@link #MIN_LOW_RATING_COMMENT} characters are required (checked in the service).
 */
public record ReviewRequest(
        @NotNull @Min(1) @Max(5) Integer rating,
        @Size(max = 1000) String comment,
        LowRatingReason lowRatingReason) {

    public static final int MIN_LOW_RATING_COMMENT = 20;

    public ReviewRequest(Integer rating, String comment) {
        this(rating, comment, null);
    }
}
