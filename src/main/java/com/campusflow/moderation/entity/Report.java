package com.campusflow.moderation.entity;

import com.campusflow.comment.entity.ItemComment;
import com.campusflow.item.entity.Item;
import com.campusflow.review.entity.Review;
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
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

/**
 * A user's report about a listing, a review, a comment or another user. {@code targetUser} is always
 * the person concerned (item owner, review or comment author, or the reported user), so reports can be grouped by user.
 */
@Entity
@Table(name = "reports")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Report {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Null for reports the system filed by itself (see {@link #automatic}). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reporter_id")
    private User reporter;

    /** Filed by the keyword filter instead of a student. */
    @Builder.Default
    @Column(nullable = false)
    private boolean automatic = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false)
    private ReportTargetType targetType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_item_id")
    private Item targetItem;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_review_id")
    private Review targetReview;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_comment_id")
    private ItemComment targetComment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "target_user_id", nullable = false)
    private User targetUser;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReportReason reason;

    @Column(length = 1000)
    private String details;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReportStatus status = ReportStatus.OPEN;

    @Enumerated(EnumType.STRING)
    private ModerationAction action;

    @Column(name = "resolution_note", length = 1000)
    private String resolutionNote;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "handled_by")
    private User handledBy;

    @Column(name = "handled_at")
    private Instant handledAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    public boolean isOpen() {
        return status == ReportStatus.OPEN;
    }

    public void close(ReportStatus newStatus, ModerationAction takenAction, String note, User moderator) {
        this.status = newStatus;
        this.action = takenAction;
        this.resolutionNote = note;
        this.handledBy = moderator;
        this.handledAt = Instant.now();
    }
}
