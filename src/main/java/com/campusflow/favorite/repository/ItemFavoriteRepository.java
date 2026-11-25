package com.campusflow.favorite.repository;

import com.campusflow.favorite.entity.ItemFavorite;
import com.campusflow.item.entity.ItemStatus;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ItemFavoriteRepository extends JpaRepository<ItemFavorite, ItemFavorite.Key> {

    /** Saved items that are still visible, newest saved first. */
    @EntityGraph(attributePaths = {"item", "item.owner", "item.category"})
    @Query(value = """
            select f from ItemFavorite f
            where f.id.userId = :userId and f.item.status in :statuses
            order by f.createdAt desc, f.id.itemId desc
            """,
            countQuery = """
            select count(f) from ItemFavorite f
            where f.id.userId = :userId and f.item.status in :statuses
            """)
    Page<ItemFavorite> findVisibleForUser(@Param("userId") Long userId,
            @Param("statuses") Collection<ItemStatus> statuses, Pageable pageable);

    @Query("select f.id.itemId from ItemFavorite f where f.id.userId = :userId")
    List<Long> findItemIdsByUserId(@Param("userId") Long userId);

    long countByIdUserId(Long userId);

    long countByIdItemId(Long itemId);

    /** How often the owner's (not deleted) listings were saved by others. */
    @Query("select count(f) from ItemFavorite f where f.item.owner.id = :ownerId and f.item.status <> :deleted")
    long countForOwner(@Param("ownerId") Long ownerId, @Param("deleted") ItemStatus deleted);
}
