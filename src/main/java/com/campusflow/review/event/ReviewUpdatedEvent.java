package com.campusflow.review.event;

import com.campusflow.review.entity.Review;

/** The writer changed a review, or marked it resolved; the reviewed person is told. */
public record ReviewUpdatedEvent(Review review, boolean resolved) {
}
