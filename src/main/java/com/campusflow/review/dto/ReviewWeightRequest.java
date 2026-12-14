package com.campusflow.review.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A moderator makes a review count less (or normal again) without hiding it. */
public record ReviewWeightRequest(@NotNull Boolean reduced, @Size(max = 500) String note) {
}
