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
    @Column(name = "delivery_method", nullable = false)
    private DeliveryMethod deliveryMethod = DeliveryMethod.MEETUP;

    /** Recipient name, phone and address for SHIPPING; only the seller of this deal (and staff handling it) see it. */
    @Column(name = "shipping_address", length = 500)
    private String shippingAddress;

    /** When the buyer's online payment arrived; a shipping seller must send the item soon after. */
    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    @Column(name = "shipping_carrier", length = 60)
    private String shippingCarrier;

    @Column(name = "tracking_code", length = 60)
    private String trackingCode;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExchangeStatus status = ExchangeStatus.PENDING;

    /** When the seller (or the buyer, for a counter-offer) closed the deal. */
    @Column(name = "accepted_at")
    private Instant acceptedAt;

    /** Deals that must be paid online first are cancelled if not paid by then. */
    @Column(name = "pay_by")
    private Instant payBy;

    /** Both sides were reminded that this meetup deal has not moved; it is cancelled a few days later. */
    @Column(name = "stale_reminded_at")
    private Instant staleRemindedAt;

    /** When the giver said the item was handed over; the receiver then has a few days to answer. */
    @Column(name = "delivered_at")
    private Instant deliveredAt;

    /**
     * The receiver said they did not get the item (or reported a problem to the team), so the deal is
     * never completed automatically: the receiver confirms after all, or staff decide.
     */
    @Builder.Default
    @Column(name = "receiver_objected", nullable = false)
    private boolean receiverObjected = false;

    /** True when the receiver confirmed receipt themselves (not completed automatically). */
    @Builder.Default
    @Column(name = "receiver_confirmed", nullable = false)
    private boolean receiverConfirmed = false;

    /** When the deal was completed; the complaint window starts here. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** Optimistic lock: e.g. an accept and a cancel at the same moment cannot both succeed. */
    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public boolean isShipping() {
        return deliveryMethod == DeliveryMethod.SHIPPING;
    }

    /** What the buyer pays online: the agreed price. Shipping is paid to the courier on delivery. */
    public BigDecimal amountDue() {
        return agreedPrice != null ? agreedPrice : item.getPrice();
    }

    /** Shipping deals, and listings that only accept prepaid buyers, must be paid online before the hand-over. */
    public boolean requiresPrepayment() {
        return isShipping() || item.isPrepaidOnly();
    }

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
