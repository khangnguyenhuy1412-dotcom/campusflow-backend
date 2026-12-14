package com.campusflow.review.repository;

import com.campusflow.review.entity.ReviewEdit;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReviewEditRepository extends JpaRepository<ReviewEdit, Long> {

    List<ReviewEdit> findByReviewIdOrderByIdAsc(Long reviewId);
}
