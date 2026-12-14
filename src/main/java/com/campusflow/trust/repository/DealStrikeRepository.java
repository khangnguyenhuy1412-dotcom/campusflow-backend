package com.campusflow.trust.repository;

import com.campusflow.trust.entity.DealStrike;
import com.campusflow.trust.entity.StrikeKind;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DealStrikeRepository extends JpaRepository<DealStrike, Long> {

    /** Strikes that count towards a block: not warnings, not pardoned, recent. */
    long countByUserIdAndCountsTrueAndPardonedAtIsNullAndCreatedAtAfter(Long userId, Instant since);

    long countByUserIdAndKindInAndPardonedAtIsNull(Long userId, Collection<StrikeKind> kinds);

    boolean existsByUserIdAndExchangeRequestIdAndKind(Long userId, Long exchangeRequestId, StrikeKind kind);

    @EntityGraph(attributePaths = {"exchangeRequest", "createdBy", "pardonedBy"})
    List<DealStrike> findByUserIdOrderByIdDesc(Long userId);
}
