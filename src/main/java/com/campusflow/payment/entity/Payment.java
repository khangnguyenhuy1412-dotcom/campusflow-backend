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

    public void close(PaymentStatus finalStatus, Instant at) {
        status = finalStatus;
        closedAt = at;
    }
}
