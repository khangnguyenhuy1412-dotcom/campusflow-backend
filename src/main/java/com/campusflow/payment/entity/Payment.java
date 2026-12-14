package com.campusflow.payment.entity;

import com.campusflow.exchange.entity.ExchangeRequest;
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
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

/**
 * One payment attempt for a SALE exchange. Escrow model:
 * <pre>
 * PENDING --gateway ok--> PAID --hand-over confirmed--> SETTLED (released to the seller)
 *    |                      +--deal cancelled--------> REFUNDED (back to the buyer)
 *    +--gateway failed--> FAILED
 *    +--not paid in time--> EXPIRED
 * </pre>
 * With real money (payOS) nothing is released or refunded automatically: the hand-over moves a
 * held payment to RELEASE_PENDING and a cancelled deal to REFUND_PENDING, and an admin pays out.
 */
@Entity
@Table(name = "payments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "exchange_request_id", nullable = false)
    private ExchangeRequest exchangeRequest;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payer_id", nullable = false)
    private User payer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payee_id", nullable = false)
    private User payee;

    /** The item price when the payment started; later price edits do not change it. */
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentProvider provider;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status = PaymentStatus.PENDING;

    @Column(name = "txn_ref", nullable = false, length = 40, unique = true)
    private String txnRef;

    /** payOS order code (numeric, unique per channel); null for the simulator. */
    @Column(name = "order_code", unique = true)
    private Long orderCode;

    /** The provider's id for the checkout (payOS paymentLinkId). */
    @Column(name = "gateway_link_id", length = 64)
    private String gatewayLinkId;

    /** Where the buyer pays: payOS's hosted page, or the simulator page of the web app. */
    @Column(name = "checkout_url", length = 500)
    private String checkoutUrl;

    /** VietQR content to show the QR code inside the app (payOS); null for the simulator. */
    @Column(name = "qr_code", length = 1000)
    private String qrCode;

    /** What actually arrived, as reported by the provider. */
    @Column(name = "paid_amount", precision = 12, scale = 2)
    private BigDecimal paidAmount;

    /**
     * When staff split the money after a complaint: the part refunded to the buyer; the rest goes to
     * the seller. Null means the whole amount goes one way.
     */
    @Column(name = "refund_amount", precision = 12, scale = 2)
    private BigDecimal refundAmount;

    /** Bank reference of the admin's refund transfer to the buyer. */
    @Column(name = "refund_reference", length = 100)
    private String refundReference;

    @Column(name = "refunded_at")
    private Instant refundedAt;

    /** Bank transaction reference of the buyer's transfer. */
    @Column(name = "gateway_reference", length = 100)
    private String gatewayReference;

    /** Why money is waiting for an admin (amount mismatch, paid after the deal ended...). */
    @Column(length = 255)
    private String note;

    /** Bank reference of the admin's manual transfer (refund to the buyer or payout to the seller). */
    @Column(name = "payout_reference", length = 100)
    private String payoutReference;

    /** The account the money was sent to, as it was at that moment (bank, number, holder). */
    @Column(name = "payout_account", length = 255)
    private String payoutAccount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payout_by")
    private User payoutBy;

    @Column(name = "payout_at")
    private Instant payoutAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** When the payment reached a final state (settled, refunded, failed or expired). */
    @Column(name = "closed_at")
    private Instant closedAt;

    /** Gateway callbacks can arrive twice; the optimistic lock makes the second one fail instead of double-applying. */
    @Version
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    public boolean isPayer(Long userId) {
        return payer.getId().equals(userId);
    }

    public boolean isParticipant(Long userId) {
        return isPayer(userId) || payee.getId().equals(userId);
    }

    /** What arrived from the buyer (the requested amount if the provider did not say). */
    public BigDecimal received() {
        return paidAmount != null ? paidAmount : amount;
    }

    /** What goes back to the buyer: the split part, or everything. */
    public BigDecimal refundDue() {
        return refundAmount != null ? refundAmount : received();
    }

    /** What goes to the seller: everything, or what is left after a split refund. */
    public BigDecimal payoutDue() {
        return refundAmount != null ? received().subtract(refundAmount) : received();
    }

    public void close(PaymentStatus finalStatus, Instant at) {
        status = finalStatus;
        closedAt = at;
    }
}
