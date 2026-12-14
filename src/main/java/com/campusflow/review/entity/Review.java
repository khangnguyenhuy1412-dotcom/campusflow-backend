package com.campusflow.review.entity;

import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

/** A rating one participant gives the other after a completed exchange (one per participant). */
@Entity
@Table(name = "reviews")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Review {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exchange_request_id", nullable = false)
    private ExchangeRequest exchangeRequest;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reviewer_id", nullable = false)
    private User reviewer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reviewee_id", nullable = false)
    private User reviewee;

    @Column(nullable = false)
    private int rating;

    @Column(length = 1000)
    private String comment;

    /** How the deal behind the review was verified; decides how much the review counts. */
    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(name = "deal_kind", nullable = false)
    private ReviewDealKind dealKind = ReviewDealKind.IN_PERSON;

    /** Required for 1-2 stars, so a low rating always says what went wrong. */
    @Enumerated(EnumType.STRING)
    @Column(name = "low_rating_reason")
    private LowRatingReason lowRatingReason;

    /** The reviewed person's public answer, e.g. their side of the story after a 1-star review. */
    @Column(length = 1000)
    private String reply;

    @Column(name = "replied_at")
    private Instant repliedAt;

    /** Hidden by a moderator (e.g. a false review): not shown and not counted in the reputation score. */
    @Builder.Default
    @Column(nullable = false)
    private boolean hidden = false;

    @Builder.Default
    @Column(name = "edit_count", nullable = false)
    private int editCount = 0;

    @Column(name = "edited_at")
    private Instant editedAt;

    /** The writer confirmed the problem was settled with the other side; from then on the rating can only go up. */
    @Column(name = "resolved_at")
    private Instant resolvedAt;

    /** One side asked the moderation team to look at this review and the report is still open. */
    @Builder.Default
    @Column(name = "under_review", nullable = false)
    private boolean underReview = false;

    /** A moderator kept the review visible but made it count less (instead of hiding it). */
    @Builder.Default
    @Column(name = "weight_reduced", nullable = false)
    private boolean weightReduced = false;

    /** Staff-only flag: a low rating posted right after receiving a low rating from the same person. */
    @Builder.Default
    @Column(name = "suspected_retaliation", nullable = false)
    private boolean suspectedRetaliation = false;

    /** Staff-only flag: complains about the item although the writer confirmed receipt without reporting a problem. */
    @Builder.Default
    @Column(name = "contradicts_deal", nullable = false)
    private boolean contradictsDeal = false;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    public static final Duration EDIT_WINDOW = Duration.ofDays(30);
    public static final int MAX_EDITS = 2;
    /** A rating can still be lowered this soon after posting (to fix a slip), unless the two sides already talked. */
    public static final Duration LOWER_WINDOW = Duration.ofHours(24);

    public boolean isWrittenBy(Long userId) {
        return reviewer.getId().equals(userId);
    }

    public boolean isAbout(Long userId) {
        return reviewee.getId().equals(userId);
    }

    public boolean involves(Long userId) {
        return isWrittenBy(userId) || isAbout(userId);
    }

    public Instant editableUntil() {
        return createdAt == null ? null : createdAt.plus(EDIT_WINDOW);
    }

    /** How much this review counts in the reputation score. */
    public double weight() {
        return dealKind.weight() * (weightReduced ? 0.25 : 1.0);
    }
}
