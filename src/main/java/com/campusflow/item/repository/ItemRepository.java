package com.campusflow.item.repository;

import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.entity.ItemCondition;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ItemRepository extends JpaRepository<Item, Long>, JpaSpecificationExecutor<Item> {

    /** Loads owner and category in the same query to avoid one extra query per item (N+1). */
    @Override
    @EntityGraph(attributePaths = {"owner", "category"})
    Page<Item> findAll(Specification<Item> spec, Pageable pageable);

    @EntityGraph(attributePaths = {"owner", "category"})
    Optional<Item> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"owner", "category"})
    Page<Item> findByOwnerIdAndStatusIn(Long ownerId, Collection<ItemStatus> statuses, Pageable pageable);

    boolean existsByCategoryId(Long categoryId);

    /** Atomic, so concurrent views are never lost and the item's optimistic lock is not touched. */
    @Modifying
    @Query("update Item i set i.viewCount = i.viewCount + 1 where i.id = :id")
    int incrementViews(@Param("id") Long id);

    /** Available listings nobody refreshed since {@code cutoff}, with their owners (for the notification). */
    @EntityGraph(attributePaths = "owner")
    List<Item> findByStatusAndBumpedAtBefore(ItemStatus status, Instant cutoff);

    @Query("select i.status as status, count(i) as count from Item i where i.owner.id = :ownerId group by i.status")
    List<StatusCount> countByStatusForOwner(@Param("ownerId") Long ownerId);

    @Query("select coalesce(sum(i.viewCount), 0) from Item i where i.owner.id = :ownerId and i.status <> com.campusflow.item.entity.ItemStatus.DELETED")
    long sumViewsForOwner(@Param("ownerId") Long ownerId);

    /** What buyers paid for completed SALE deals (the negotiated price when there was one), newest first. */
    @Query("""
            select coalesce(e.agreedPrice, i.price) from ExchangeRequest e join e.item i
            where e.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED
              and i.itemType = com.campusflow.item.entity.ItemType.SALE and i.price > 0
              and i.category.id = :categoryId and (:condition is null or i.condition = :condition)
            order by e.updatedAt desc
            """)
    List<BigDecimal> completedSalePrices(@Param("categoryId") Long categoryId,
            @Param("condition") ItemCondition condition, Pageable pageable);

    /** Asking prices of open SALE listings, newest first. */
    @Query("""
            select i.price from Item i
            where i.status = com.campusflow.item.entity.ItemStatus.AVAILABLE
              and i.itemType = com.campusflow.item.entity.ItemType.SALE and i.price > 0
              and i.category.id = :categoryId and (:condition is null or i.condition = :condition)
            order by i.bumpedAt desc
            """)
    List<BigDecimal> listedSalePrices(@Param("categoryId") Long categoryId,
            @Param("condition") ItemCondition condition, Pageable pageable);

    /** Open listings in a category other than the given item, freshest first (ranked further in Java). */
    @EntityGraph(attributePaths = {"owner", "category"})
    @Query("""
            select i from Item i
            where i.status = com.campusflow.item.entity.ItemStatus.AVAILABLE
              and i.category.id = :categoryId and i.id <> :excludeId
            order by i.bumpedAt desc
            """)
    List<Item> findSimilarCandidates(@Param("categoryId") Long categoryId, @Param("excludeId") Long excludeId,
            Pageable pageable);

    interface StatusCount {
        ItemStatus getStatus();

        long getCount();
    }
}
