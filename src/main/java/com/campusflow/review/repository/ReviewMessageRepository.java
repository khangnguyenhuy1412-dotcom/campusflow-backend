package com.campusflow.review.repository;

import com.campusflow.review.entity.ReviewMessage;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReviewMessageRepository extends JpaRepository<ReviewMessage, Long> {

    @EntityGraph(attributePaths = "sender")
    List<ReviewMessage> findByReviewIdOrderByIdAsc(Long reviewId, Pageable pageable);

    boolean existsByReviewId(Long reviewId);
}
