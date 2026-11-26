package com.campusflow.urgent.repository;

import com.campusflow.urgent.entity.UrgentResponse;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UrgentResponseRepository extends JpaRepository<UrgentResponse, Long> {

    @EntityGraph(attributePaths = "user")
    List<UrgentResponse> findByRequestIdOrderByIdAsc(Long requestId);

    Optional<UrgentResponse> findByRequestIdAndUserId(Long requestId, Long userId);

    boolean existsByRequestIdAndUserId(Long requestId, Long userId);

    interface ResponseCount {
        Long getRequestId();

        long getCount();
    }

    @Query("select r.request.id as requestId, count(r) as count from UrgentResponse r where r.request.id in :ids group by r.request.id")
    List<ResponseCount> countByRequestIds(@Param("ids") Collection<Long> ids);
}
