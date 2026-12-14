package com.campusflow.item.entity;

import com.campusflow.category.entity.Category;
import com.campusflow.user.entity.User;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
@Table(name = "items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Item {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User owner;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_type", nullable = false)
    private ItemType itemType;

    @Builder.Default
    @Column(precision = 12, scale = 2)
    private BigDecimal price = BigDecimal.ZERO;

    @Column(name = "exchange_preference")
    private String exchangePreference;

    @Enumerated(EnumType.STRING)
    @Column(name = "condition_type", nullable = false)
    private ItemCondition condition;

    private String location;

    /** SALE only: the seller can send the item by post; the buyer pays the shipping fee to the courier. */
    @Builder.Default
    @Column(name = "shipping_available", nullable = false)
    private boolean shippingAvailable = false;

    /** SALE only: the buyer must pay online within the pay window after acceptance, even for a meetup. */
    @Builder.Default
    @Column(name = "prepaid_only", nullable = false)
    private boolean prepaidOnly = false;

    /** When the listing was posted, bumped or shown again; "newest" sorting uses this. */
    @Builder.Default
    @Column(name = "bumped_at", nullable = false)
    private Instant bumpedAt = Instant.now();

    /** Only ever changed by an atomic SQL increment (ItemRepository.incrementViews), never by saving the entity. */
    @Column(name = "view_count", insertable = false, updatable = false)
    private int viewCount;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ItemStatus status = ItemStatus.AVAILABLE;

    /** Optimistic lock: concurrent changes to the same item fail instead of overwriting each other. */
    @Version
    private Long version;

    @Builder.Default
    @OneToMany(mappedBy = "item", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<ItemImage> images = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public boolean isOwnedBy(Long userId) {
        return owner.getId().equals(userId);
    }

    /** Only listings that are not part of a deal can be edited by the owner. */
    public boolean isEditable() {
        return status == ItemStatus.AVAILABLE || status == ItemStatus.HIDDEN;
    }

    public Optional<ItemImage> primaryImage() {
        return images.stream().filter(ItemImage::isPrimary).findFirst()
                .or(() -> images.stream().findFirst());
    }
}
