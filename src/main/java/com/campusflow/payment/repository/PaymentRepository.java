package com.campusflow.payment.repository;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentStatus;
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
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    Optional<Payment> findByTxnRef(String txnRef);

    @Query("""
            select count(distinct p.exchangeRequest.id) from Payment p
            where p.status = com.campusflow.payment.entity.PaymentStatus.SETTLED
              and p.exchangeRequest.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED
              and p.exchangeRequest.handoverVerified = true
              and (p.payer.id = :userId or p.payee.id = :userId)
            """)
    long countVerifiedSettlements(@Param("userId") Long userId);

    /** Newest attempt first. */
    @EntityGraph(attributePaths = {"payer", "payee"})
    List<Payment> findByExchangeRequestIdOrderByIdDesc(Long exchangeRequestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Payment> findByExchangeRequestIdAndStatusIn(Long exchangeRequestId, Collection<PaymentStatus> statuses);

    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    @Query(value = "select p from Payment p where p.payer.id = :userId or p.payee.id = :userId order by p.id desc",
            countQuery = "select count(p) from Payment p where p.payer.id = :userId or p.payee.id = :userId")
    Page<Payment> findForUser(@Param("userId") Long userId, Pageable pageable);

    @Modifying
    @Query("""
            update Payment p set p.status = com.campusflow.payment.entity.PaymentStatus.EXPIRED, p.closedAt = :now
            where p.status = com.campusflow.payment.entity.PaymentStatus.PENDING and p.expiresAt < :now
            """)
    int expirePending(@Param("now") Instant now);
}
