package com.campusflow.review.event;

import com.campusflow.review.entity.Review;

/** One side of a review sent a private message about it; the other side is told. */
public record ReviewMessageEvent(Review review, Long senderId) {
}
