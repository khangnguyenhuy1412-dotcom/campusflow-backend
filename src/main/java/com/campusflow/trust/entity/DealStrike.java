package com.campusflow.trust.entity;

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
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

/** One time a user spoiled a deal. Pardoned strikes are kept (transparency) but no longer count. */
@Entity
@Table(name = "deal_strikes")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DealStrike {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "exchange_request_id")
    private ExchangeRequest exchangeRequest;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private StrikeKind kind;

    /** False for warnings: shown, but not counted towards a block. */
    @Builder.Default
    @Column(nullable = false)
    private boolean counts = true;

    @Column(length = 500)
    private String note;

    /** Staff member who recorded it; null when recorded automatically. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    @Column(name = "pardoned_at")
    private Instant pardonedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pardoned_by")
    private User pardonedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    public boolean isActive() {
        return counts && pardonedAt == null;
    }
}
