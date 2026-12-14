package com.campusflow.dispute.repository;

import com.campusflow.dispute.entity.Dispute;
import com.campusflow.dispute.entity.DisputeStatus;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DisputeRepository extends JpaRepository<Dispute, Long> {

    String DETAILS = "exchangeRequest";

    @EntityGraph(attributePaths = {DETAILS, "exchangeRequest.item", "exchangeRequest.item.owner", "exchangeRequest.requester", "resolvedBy"})
    Optional<Dispute> findByExchangeRequestId(Long exchangeRequestId);

    @EntityGraph(attributePaths = {DETAILS, "exchangeRequest.item", "exchangeRequest.item.owner", "exchangeRequest.requester", "resolvedBy"})
    Optional<Dispute> findWithDetailsById(Long id);

    long countByStatus(com.campusflow.dispute.entity.DisputeStatus status);

    /** Complaints decided against this user as the seller (giver) of the deal. */
    long countByStatusAndExchangeRequest_Item_Owner_Id(com.campusflow.dispute.entity.DisputeStatus status, Long ownerId);

    /** Complaints this user opened as the buyer (receiver) that ended in the given status. */
    long countByStatusAndExchangeRequest_Requester_Id(DisputeStatus status, Long requesterId);

    /** Open complaints first, oldest first within a status, so nobody waits forever. */
    @EntityGraph(attributePaths = {DETAILS, "exchangeRequest.item", "exchangeRequest.item.owner", "exchangeRequest.requester"})
    @Query(value = """
            select d from Dispute d where (:status is null or d.status = :status)
            order by case when d.status = com.campusflow.dispute.entity.DisputeStatus.OPEN then 0 else 1 end, d.createdAt asc
            """,
            countQuery = "select count(d) from Dispute d where (:status is null or d.status = :status)")
    Page<Dispute> findQueue(@Param("status") DisputeStatus status, Pageable pageable);
}
