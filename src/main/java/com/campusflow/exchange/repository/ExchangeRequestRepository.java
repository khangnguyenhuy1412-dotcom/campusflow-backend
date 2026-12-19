package com.campusflow.exchange.repository;

import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import java.time.Instant;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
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

    /** Serialize attempts to open the checkout for the same deal. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from ExchangeRequest e where e.id = :id")
    Optional<ExchangeRequest> lockForPayment(@Param("id") Long id);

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

    /**
     * Returns for the staff queue: still open ones ({@code status = ACCEPTED}), disputed first when
     * {@code disputed} is true, otherwise only those still waiting for the giver; oldest first.
     */
    @EntityGraph(attributePaths = {"item", "item.owner", "requester"})
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.returnRequestedAt is not null
              and ((:disputed = true and e.returnDisputedAt is not null)
                   or (:disputed = false and e.returnDisputedAt is null))
            order by e.returnRequestedAt asc
            """)
    List<ExchangeRequest> findOpenReturns(@Param("disputed") boolean disputed, Pageable page);

    long countByStatusAndReturnDisputedAtIsNotNull(ExchangeStatus status);

    /** Items sent back before the deadline that the giver neither confirmed nor disputed. */
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.returnSentAt <= :deadline and e.returnDisputedAt is null
            """)
    List<ExchangeRequest> findUnconfirmedReturns(@Param("deadline") Instant deadline);

    /** How many items a user sent back as the receiver, since the given time (returns in progress included). */
    @Query("""
            select count(e) from ExchangeRequest e
            where e.requester.id = :userId and e.returnRequestedAt is not null and e.returnRequestedAt >= :since
            """)
    long countReturnsSince(@Param("userId") Long userId, @Param("since") Instant since);

    /** Paid SHIPPING deals the seller has not shipped since before the deadline. */
    @Query("""
            select e from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
              and e.deliveryMethod = com.campusflow.exchange.entity.DeliveryMethod.SHIPPING
              and e.shippedAt is null
              and (e.paidAt <= :deadline
                   or (e.item.itemType <> com.campusflow.item.entity.ItemType.SALE and e.acceptedAt <= :deadline))
            """)
    List<ExchangeRequest> findUnshipped(@Param("deadline") Instant deadline);

    /** How many confirmed deals and gifts a user has, for the public profile. */
    @Query("""
            select count(e) as deals,
                   count(case when e.item.owner.id = :userId and e.item.itemType = com.campusflow.item.entity.ItemType.GIVEAWAY
                              then 1 else null end) as gifts
            from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED and e.receiverConfirmed = true
              and (e.item.owner.id = :userId or e.requester.id = :userId)
              and not exists (
                  select 1 from Payment p
                  where p.exchangeRequest.id = e.id and p.status = com.campusflow.payment.entity.PaymentStatus.REFUNDED
              )
              and not exists (
                  select 1 from Dispute d
                  where d.exchangeRequest.id = e.id
                    and d.status in (com.campusflow.dispute.entity.DisputeStatus.OPEN,
                                     com.campusflow.dispute.entity.DisputeStatus.RESOLVED_FOR_BUYER)
              )
              and not exists (
                  select 1 from Report rep
                  where rep.targetType = com.campusflow.moderation.entity.ReportTargetType.ITEM
                    and (rep.targetItem = e.item or (e.offeredItem is not null and rep.targetItem = e.offeredItem))
                    and rep.reason in (com.campusflow.moderation.entity.ReportReason.SCAM,
                                       com.campusflow.moderation.entity.ReportReason.COUNTERFEIT)
                    and rep.status = com.campusflow.moderation.entity.ReportStatus.RESOLVED
                    and rep.action in (com.campusflow.moderation.entity.ModerationAction.REMOVE_ITEM,
                                       com.campusflow.moderation.entity.ModerationAction.BAN_USER)
              )
            """)
    VerifiedCounts verifiedCounts(@Param("userId") Long userId);

    interface VerifiedCounts {
        long getDeals();
        long getGifts();
    }

    /** Completed deals of a user that the receiver confirmed themselves (used for badges and trust). */
    @Query("""
            select e.item.owner.id as ownerId, e.requester.id as requesterId, e.item.itemType as itemType,
                   e.offeredItem.id as offeredItemId, e.item.category.slug as categorySlug
            from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED and e.receiverConfirmed = true
              and (e.item.owner.id = :userId or e.requester.id = :userId)
              and not exists (
                  select 1 from Payment p
                  where p.exchangeRequest.id = e.id and p.status = com.campusflow.payment.entity.PaymentStatus.REFUNDED
              )
              and not exists (
                  select 1 from Dispute d
                  where d.exchangeRequest.id = e.id
                    and d.status in (com.campusflow.dispute.entity.DisputeStatus.OPEN,
                                     com.campusflow.dispute.entity.DisputeStatus.RESOLVED_FOR_BUYER)
              )
              and not exists (
                  select 1 from Report rep
                  where rep.targetType = com.campusflow.moderation.entity.ReportTargetType.ITEM
                    and (rep.targetItem = e.item or (e.offeredItem is not null and rep.targetItem = e.offeredItem))
                    and rep.reason in (com.campusflow.moderation.entity.ReportReason.SCAM,
                                       com.campusflow.moderation.entity.ReportReason.COUNTERFEIT)
                    and rep.status = com.campusflow.moderation.entity.ReportStatus.RESOLVED
                    and rep.action in (com.campusflow.moderation.entity.ModerationAction.REMOVE_ITEM,
                                       com.campusflow.moderation.entity.ModerationAction.BAN_USER)
              )
            """)
    List<VerifiedDeal> findVerifiedDeals(@Param("userId") Long userId);

    interface VerifiedDeal {
        Long getOwnerId();

        Long getRequesterId();

        Long getOfferedItemId();

        String getCategorySlug();

        com.campusflow.item.entity.ItemType getItemType();
    }
}
