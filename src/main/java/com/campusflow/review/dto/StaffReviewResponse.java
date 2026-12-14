package com.campusflow.review.dto;

import com.campusflow.review.entity.ReviewEdit;
import java.time.Instant;
import java.util.List;

/**
 * A review as moderators see it when someone asked them to mediate: the public review plus the
 * automatic flags, what it said before each edit, and how the writer reviews people in general.
 *
 * @param reviewsGiven     reviews the writer has written in total
 * @param lowRatingsGiven  of those, how many were 1-2 stars
 * @param messageCount     messages the two sides exchanged about this review
 */
public record StaffReviewResponse(
        ReviewResponse review,
        boolean suspectedRetaliation,
        boolean contradictsDeal,
        boolean weightReduced,
        double weight,
        List<Edit> edits,
        long reviewsGiven,
        long lowRatingsGiven,
        long messageCount) {

    public record Edit(int oldRating, int newRating, String oldComment, Instant editedAt) {

        public static Edit from(ReviewEdit edit) {
            return new Edit(edit.getOldRating(), edit.getNewRating(), edit.getOldComment(), edit.getEditedAt());
        }
    }
}
