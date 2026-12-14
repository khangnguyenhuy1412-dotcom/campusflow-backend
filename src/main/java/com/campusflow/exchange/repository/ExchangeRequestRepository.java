package com.campusflow.exchange.repository;

import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExchangeRequestRepository extends JpaRepository<ExchangeRequest, Long> {

    @EntityGraph(attributePaths = {"item", "item.owner", "item.category", "requester", "offeredItem", "offeredItem.owner",
            "offeredItem.category"})
    Optional<ExchangeRequest> findWithDetailsById(Long id);

    /** Requests the user has sent. A null status means all statuses. */
    @EntityGraph(attributePaths = {"item", "item.owner", "item.category", "requester", "offeredItem", "offeredItem.owner",
            "offeredItem.category"})
    @Query("""
            select r from ExchangeRequest r
            where r.requester.id = :userId and (:status is null or r.status = :status)
            """)
    Page<ExchangeRequest> findSent(@Param("userId") Long userId, @Param("status") ExchangeStatus status,
            Pageable pageable);

    /** Requests for items the user owns. A null status means all statuses. */
    @EntityGraph(attributePaths = {"item", "item.owner", "item.category", "requester", "offeredItem", "offeredItem.owner",
            "offeredItem.category"})
    @Query("""
            select r from ExchangeRequest r
            where r.item.owner.id = :userId and (:status is null or r.status = :status)
            """)
    Page<ExchangeRequest> findReceived(@Param("userId") Long userId, @Param("status") ExchangeStatus status,
            Pageable pageable);

    boolean existsByItemIdAndRequesterIdAndStatusIn(Long itemId, Long requesterId, Collection<ExchangeStatus> statuses);

    List<ExchangeRequest> findByItemIdAndStatus(Long itemId, ExchangeStatus status);

    @EntityGraph(attributePaths = {"item", "item.owner", "requester"})
    List<ExchangeRequest> findByOfferedItemIdAndStatus(Long offeredItemId, ExchangeStatus status);

    @EntityGraph(attributePaths = {"item", "item.owner", "requester", "offeredItem"})
    List<ExchangeRequest> findByItemIdAndStatusIn(Long itemId, Collection<ExchangeStatus> statuses);

    @EntityGraph(attributePaths = {"item", "item.owner", "requester", "offeredItem"})
    List<ExchangeRequest> findByOfferedItemIdAndStatusIn(Long offeredItemId, Collection<ExchangeStatus> statuses);

    long countByRequesterIdAndStatus(Long requesterId, ExchangeStatus status);

    long countByItemOwnerIdAndStatus(Long ownerId, ExchangeStatus status);

    /** Deals a user completed as buyer or seller. */
    @Query("""
            select count(e) from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED
              and (e.requester.id = :userId or e.item.owner.id = :userId)
            """)
    long countCompletedFor(@Param("userId") Long userId);

    /** Accepted deals that must be paid online and were not paid in time. */
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.payBy <= :now and e.paidAt is null
            """)
    List<ExchangeRequest> findUnpaid(@Param("now") Instant now);

    /** Accepted meetup deals nobody moved forward since before the deadline (no hand-over, no objection). */
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.deliveryMethod = com.campusflow.exchange.entity.DeliveryMethod.MEETUP
              and e.deliveredAt is null and e.receiverObjected = false
              and e.acceptedAt <= :deadline
            """)
    List<ExchangeRequest> findStale(@Param("deadline") Instant deadline);

    /** Accepted deals marked as delivered before the deadline whose receiver neither confirmed nor objected. */
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.deliveredAt <= :deadline and e.receiverObjected = false
            """)
    List<ExchangeRequest> findUnansweredDeliveries(@Param("deadline") Instant deadline);

    /** Paid SHIPPING deals the seller has not shipped since before the deadline. */
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.deliveryMethod = com.campusflow.exchange.entity.DeliveryMethod.SHIPPING
              and e.paidAt <= :deadline and e.shippedAt is null
            """)
    List<ExchangeRequest> findUnshipped(@Param("deadline") Instant deadline);

    /** Completed deals of a user that the receiver confirmed themselves (used for badges and trust). */
    @Query("""
            select e.item.owner.id as ownerId, e.requester.id as requesterId, e.item.itemType as itemType
            from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED and e.receiverConfirmed = true
              and (e.item.owner.id = :userId or e.requester.id = :userId)
            """)
    List<VerifiedDeal> findVerifiedDeals(@Param("userId") Long userId);

    interface VerifiedDeal {
        Long getOwnerId();

        Long getRequesterId();

        com.campusflow.item.entity.ItemType getItemType();
    }
}
