package com.campusflow.urgent.repository;

import com.campusflow.urgent.entity.UrgentRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UrgentRequestRepository extends JpaRepository<UrgentRequest, Long> {

    @EntityGraph(attributePaths = {"user", "spot", "helper", "university"})
    Optional<UrgentRequest> findWithDetailsById(Long id);

    /** Open, unexpired requests of a university, newest first (a small board, at most a few dozen). */
    @EntityGraph(attributePaths = {"user", "spot"})
    @Query("""
            select r from UrgentRequest r
            where r.university.id = :universityId and r.status = com.campusflow.urgent.entity.UrgentStatus.OPEN
              and r.expiresAt > :now
            order by r.createdAt desc
            """)
    List<UrgentRequest> findBoard(@Param("universityId") Long universityId, @Param("now") Instant now);

    /** The user's own requests of the last day, including closed ones, newest first. */
    @EntityGraph(attributePaths = {"user", "spot", "helper"})
    List<UrgentRequest> findByUserIdAndCreatedAtAfterOrderByCreatedAtDesc(Long userId, Instant since);

    @Query("""
            select count(r) from UrgentRequest r
            where r.user.id = :userId and r.status = com.campusflow.urgent.entity.UrgentStatus.OPEN and r.expiresAt > :now
            """)
    long countActiveForUser(@Param("userId") Long userId, @Param("now") Instant now);
}
