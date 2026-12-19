package com.campusflow.exchange.repository;

import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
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

    @Query("""
            select count(e) as deals,
                   count(case when e.item.owner.id = :userId and e.item.itemType = com.campusflow.item.entity.ItemType.GIVEAWAY
                              then 1 else null end) as gifts
            from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED and e.handoverVerified = true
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

    /** Completed deals of a user that were confirmed with the meetup code (used for badges). */
    @Query("""
            select e.item.owner.id as ownerId, e.requester.id as requesterId, e.item.itemType as itemType,
                   e.offeredItem.id as offeredItemId, e.item.category.slug as categorySlug
            from ExchangeRequest e
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED and e.handoverVerified = true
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
