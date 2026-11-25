package com.campusflow.exchange.entity;

import com.campusflow.item.entity.Item;
import com.campusflow.user.entity.User;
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
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import java.math.BigDecimal;

@Entity
@Table(name = "exchange_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExchangeRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The item being asked for. Its owner decides on the request. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "item_id", nullable = false)
    private Item item;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requester_id", nullable = false)
    private User requester;

    /** Item the requester offers in return; only for EXCHANGE listings. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "offered_item_id")
    private Item offeredItem;

    @Column(columnDefinition = "TEXT")
    private String message;

    /** The price proposal currently on the table (SALE only); null when nobody negotiated. */
    @Column(name = "offer_price", precision = 12, scale = 2)
    private BigDecimal offerPrice;

    @Enumerated(EnumType.STRING)
    @Column(name = "offer_by")
    private OfferParty offerBy;

    /** Fixed when the deal is accepted: the negotiated price, or the listing price without negotiation. */
    @Column(name = "agreed_price", precision = 12, scale = 2)
    private BigDecimal agreedPrice;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExchangeStatus status = ExchangeStatus.PENDING;

    /** SHA-256 of the current meetup code; the code itself is only shown to the giver once. */
    @Column(name = "handover_code_hash", length = 64)
    private String handoverCodeHash;

    @Column(name = "handover_code_expires_at")
    private Instant handoverCodeExpiresAt;

    @Builder.Default
    @Column(name = "handover_attempts", nullable = false)
    private int handoverAttempts = 0;

    /** True when the receiver confirmed the hand-over with the giver's code at the meetup. */
    @Builder.Default
    @Column(name = "handover_verified", nullable = false)
    private boolean handoverVerified = false;

    /** When the deal was completed; the complaint window starts here. */
    @Column(name = "completed_at")
    private java.time.Instant completedAt;

    /** Optimistic lock: e.g. an accept and a cancel at the same moment cannot both succeed. */
    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public User getOwner() {
        return item.getOwner();
    }

    public boolean isOwner(Long userId) {
        return item.isOwnedBy(userId);
    }

    public boolean isRequester(Long userId) {
        return requester.getId().equals(userId);
    }

    public boolean isParticipant(Long userId) {
        return isOwner(userId) || isRequester(userId);
    }

    /** The other side of the deal, seen from the given participant. */
    public User counterpartOf(Long userId) {
        return isOwner(userId) ? requester : getOwner();
    }
}
