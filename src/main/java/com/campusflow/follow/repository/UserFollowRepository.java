package com.campusflow.follow.repository;

import com.campusflow.follow.entity.UserFollow;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserFollowRepository extends JpaRepository<UserFollow, UserFollow.Key> {

    long countByIdFollowedId(Long followedId);

    long countByIdFollowerId(Long followerId);

    @EntityGraph(attributePaths = "followed")
    Page<UserFollow> findByIdFollowerIdOrderByCreatedAtDesc(Long followerId, Pageable pageable);

    @Query("select f.id.followedId from UserFollow f where f.id.followerId = :followerId")
    List<Long> findFollowedIds(@Param("followerId") Long followerId);

    /** Active followers of a seller, for the "new listing" notification. */
    @Query("""
            select f.follower from UserFollow f
            where f.id.followedId = :followedId and f.follower.active = true
            """)
    List<com.campusflow.user.entity.User> findActiveFollowers(@Param("followedId") Long followedId);
}
