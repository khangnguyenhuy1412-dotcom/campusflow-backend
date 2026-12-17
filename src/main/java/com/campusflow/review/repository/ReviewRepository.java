package com.campusflow.review.repository;

import com.campusflow.review.entity.Review;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    boolean existsByExchangeRequestIdAndReviewerId(Long exchangeRequestId, Long reviewerId);

    @EntityGraph(attributePaths = {"reviewer", "reviewee", "exchangeRequest", "exchangeRequest.item"})
    Optional<Review> findWithDetailsById(Long id);

    /** Public reviews of a user; reviews hidden by a moderator are left out. */
    @EntityGraph(attributePaths = {"reviewer", "exchangeRequest", "exchangeRequest.item"})
    Page<Review> findByRevieweeIdAndHiddenFalse(Long revieweeId, Pageable pageable);

    /** The badge uses independent, verified feedback. The public rating still includes all visible reviews. */
    @Query("""
            select count(distinct r.reviewer.id) as reviewers, count(r) as total, avg(r.rating) as average
            from Review r
            where r.reviewee.id = :userId and r.hidden = false and r.exchangeRequest.receiverConfirmed = true
              and r.exchangeRequest.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED
            """)
    VerifiedRating verifiedRating(@Param("userId") Long userId);

    interface VerifiedRating {
        long getReviewers();
        long getTotal();
        Double getAverage();
    }

    /** Hidden reviews do not count towards the reputation score. */
    @Query("""
            select new com.campusflow.review.repository.RatingStats(avg(r.rating), count(r))
            from Review r where r.reviewee.id = :userId and r.hidden = false
            """)
    RatingStats ratingStats(@Param("userId") Long userId);

    /** Everything that counts towards a user's reputation (the weighted score needs each review's kind). */
    List<Review> findAllByRevieweeIdAndHiddenFalse(Long revieweeId);

    @EntityGraph(attributePaths = {"reviewer", "reviewee", "exchangeRequest", "exchangeRequest.item"})
    List<Review> findByExchangeRequestIdOrderByIdAsc(Long exchangeRequestId);

    Optional<Review> findByExchangeRequestIdAndReviewerId(Long exchangeRequestId, Long reviewerId);

    /** How many visible reviews of each kind a user received, for "8 qua CampusFlow, 3 gặp trực tiếp". */
    @Query("""
            select r.dealKind as kind, count(r) as count from Review r
            where r.reviewee.id = :userId and r.hidden = false group by r.dealKind
            """)
    List<KindCount> countByKind(@Param("userId") Long userId);

    long countByReviewerId(Long reviewerId);

    long countByReviewerIdAndRatingLessThanEqual(Long reviewerId, int rating);

    interface KindCount {
        com.campusflow.review.entity.ReviewDealKind getKind();

        long getCount();
    }
}
