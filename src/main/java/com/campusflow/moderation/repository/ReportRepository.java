package com.campusflow.moderation.repository;

import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.moderation.entity.ReportTargetType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * A report targets exactly one of: an item, a review, a comment, or (none of those) a user.
 * Queries use left joins: a path like r.targetItem.id would be an inner join and silently drop
 * reports of the other kinds.
 */
public interface ReportRepository extends JpaRepository<Report, Long> {

    @EntityGraph(attributePaths = {"reporter", "targetItem", "targetReview", "targetComment", "targetUser", "handledBy"})
    Optional<Report> findWithDetailsById(Long id);

    /** Moderation queue; a null status means all statuses. */
    @EntityGraph(attributePaths = {"reporter", "targetItem", "targetReview", "targetComment", "targetUser", "handledBy"})
    @Query("select r from Report r where (:status is null or r.status = :status)")
    Page<Report> findQueue(@Param("status") ReportStatus status, Pageable pageable);

    /** Stops one person from filing the same report again and again. */
    @Query("""
            select count(r) > 0 from Report r
              left join r.targetItem i left join r.targetReview rv left join r.targetComment c
            where r.reporter.id = :reporterId and r.status = com.campusflow.moderation.entity.ReportStatus.OPEN
              and r.targetType = :targetType
              and ((:itemId is not null and i.id = :itemId)
                   or (:reviewId is not null and rv.id = :reviewId)
                   or (:commentId is not null and c.id = :commentId)
                   or (:itemId is null and :reviewId is null and :commentId is null and r.targetUser.id = :userId))
            """)
    boolean existsOpenDuplicate(@Param("reporterId") Long reporterId, @Param("targetType") ReportTargetType targetType,
            @Param("itemId") Long itemId, @Param("reviewId") Long reviewId, @Param("commentId") Long commentId,
            @Param("userId") Long userId);

    /** An open automatic report about the same target already exists. */
    @Query("""
            select count(r) > 0 from Report r
              left join r.targetItem i left join r.targetReview rv left join r.targetComment c
            where r.automatic = true and r.status = com.campusflow.moderation.entity.ReportStatus.OPEN
              and r.targetType = :targetType
              and ((:itemId is not null and i.id = :itemId)
                   or (:reviewId is not null and rv.id = :reviewId)
                   or (:commentId is not null and c.id = :commentId)
                   or (:itemId is null and :reviewId is null and :commentId is null and r.targetUser.id = :userId))
            """)
    boolean existsOpenAutomatic(@Param("targetType") ReportTargetType targetType, @Param("itemId") Long itemId,
            @Param("reviewId") Long reviewId, @Param("commentId") Long commentId, @Param("userId") Long userId);

    /** Other open reports about the same thing, closed together when a moderator acts. */
    @Query("""
            select r from Report r
              left join r.targetItem i left join r.targetReview rv left join r.targetComment c
            where r.status = com.campusflow.moderation.entity.ReportStatus.OPEN and r.id <> :excludeId
              and ((:itemId is not null and i.id = :itemId)
                   or (:reviewId is not null and rv.id = :reviewId)
                   or (:commentId is not null and c.id = :commentId)
                   or (:itemId is null and :reviewId is null and :commentId is null
                       and r.targetType = com.campusflow.moderation.entity.ReportTargetType.USER
                       and r.targetUser.id = :userId))
            """)
    List<Report> findOpenForSameTarget(@Param("excludeId") Long excludeId, @Param("itemId") Long itemId,
            @Param("reviewId") Long reviewId, @Param("commentId") Long commentId, @Param("userId") Long userId);

    long countByStatus(ReportStatus status);

    /** Reports about this user or their content, for the staff assistant's look at someone's record. */
    long countByTargetUser_IdAndAutomaticFalse(Long userId);

    long countByTargetUser_IdAndAutomaticFalseAndStatus(Long userId, ReportStatus status);

    List<Report> findTop10ByTargetUser_IdAndAutomaticFalseOrderByIdDesc(Long userId);

    boolean existsByTargetReview_IdAndStatus(Long reviewId, ReportStatus status);

    boolean existsByTargetReview_Id(Long reviewId);

    @EntityGraph(attributePaths = {"reporter"})
    List<Report> findByTargetReview_IdOrderByIdAsc(Long reviewId);
}
