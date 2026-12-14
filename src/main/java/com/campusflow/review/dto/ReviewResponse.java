package com.campusflow.review.dto;

import com.campusflow.review.entity.LowRatingReason;
import com.campusflow.review.entity.Review;
import com.campusflow.review.entity.ReviewDealKind;
import com.campusflow.user.dto.UserSummaryResponse;
import java.time.Instant;

/**
 * A review as everyone sees it. Moderator-only flags (suspected retaliation, contradiction, reduced
 * weight) are left out; see StaffReviewResponse.
 *
 * @param dealKind       how the deal was verified, which decides how much the review counts
 * @param editsLeft      how many more times the writer may change it (0 once the edit window closed)
 * @param editableUntil  the writer can change it until then
 * @param lowerableUntil until then the writer may still lower the rating; null once only raising is allowed
 * @param resolvedAt     the writer confirmed the problem was settled with the other side
 * @param underReview    the moderation team is looking at it
 */
public record ReviewResponse(
        Long id,
        int rating,
        String comment,
        LowRatingReason lowRatingReason,
        ReviewDealKind dealKind,
        UserSummaryResponse reviewer,
        UserSummaryResponse reviewee,
        Long exchangeRequestId,
        String itemTitle,
        String reply,
        Instant repliedAt,
        int editCount,
        Instant editedAt,
        int editsLeft,
        Instant editableUntil,
        Instant lowerableUntil,
        Instant resolvedAt,
        boolean underReview,
        boolean hidden,
        Instant createdAt) {

    public static ReviewResponse from(Review review) {
        Instant now = Instant.now();
        Instant editableUntil = review.editableUntil();
        boolean editable = !review.isHidden() && editableUntil != null && now.isBefore(editableUntil);
        Instant lowerableUntil = review.getCreatedAt() == null || review.getResolvedAt() != null ? null
                : review.getCreatedAt().plus(Review.LOWER_WINDOW);
        return new ReviewResponse(
                review.getId(),
                review.getRating(),
                review.getComment(),
                review.getLowRatingReason(),
                review.getDealKind(),
                UserSummaryResponse.from(review.getReviewer()),
                UserSummaryResponse.from(review.getReviewee()),
                review.getExchangeRequest().getId(),
                review.getExchangeRequest().getItem().getTitle(),
                review.getReply(),
                review.getRepliedAt(),
                review.getEditCount(),
                review.getEditedAt(),
                editable ? Math.max(0, Review.MAX_EDITS - review.getEditCount()) : 0,
                editableUntil,
                lowerableUntil != null && now.isBefore(lowerableUntil) ? lowerableUntil : null,
                review.getResolvedAt(),
                review.isUnderReview(),
                review.isHidden(),
                review.getCreatedAt());
    }
}
