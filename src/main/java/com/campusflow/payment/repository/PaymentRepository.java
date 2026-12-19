package com.campusflow.payment.repository;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentStatus;
import java.time.Instant;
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

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    List<Payment> findByExchangeRequestIdAndStatusIn(Long exchangeRequestId, Collection<PaymentStatus> statuses);

    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    @Query(value = "select p from Payment p where p.payer.id = :userId or p.payee.id = :userId order by p.id desc",
            countQuery = "select count(p) from Payment p where p.payer.id = :userId or p.payee.id = :userId")
    Page<Payment> findForUser(@Param("userId") Long userId, Pageable pageable);

    @Modifying
    @Query(value = """
            UPDATE payments p SET status='EXPIRED', closed_at=:closed, version=version+1
            WHERE status='PENDING' AND expires_at < :now AND NOT EXISTS
              (SELECT 1 FROM sim_escrows e WHERE e.payment_id=p.id AND e.state IN ('REPORTED','CANCEL_REVIEW'))
            """, nativeQuery=true)
    int expirePending(@Param("now") Instant now, @Param("closed") Instant closed);

    @Modifying
    @Query(value = """
            UPDATE sim_escrows e JOIN payments p ON p.id=e.payment_id
            SET e.state='EXPIRED'
            WHERE p.status='EXPIRED' AND p.closed_at=:closed AND e.state='CREATED'
            """, nativeQuery=true)
    int expireUnreported(@Param("closed") Instant closed);
}
