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

    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    Optional<Payment> findByOrderCode(Long orderCode);

    boolean existsByOrderCode(Long orderCode);
    @Query("""
            select count(distinct p.exchangeRequest.id) from Payment p
            where p.status = com.campusflow.payment.entity.PaymentStatus.SETTLED
              and p.exchangeRequest.status = com.campusflow.exchange.entity.ExchangeStatus.COMPLETED
              and p.exchangeRequest.receiverConfirmed = true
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

    /** Money waiting for an admin, oldest first. */
    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    List<Payment> findByStatusOrderByPaidAtAscIdAsc(PaymentStatus status);

    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    Optional<Payment> findWithDetailsById(Long id);

    /** Every attempt of a deal, for staff handling a reported problem. */
    @EntityGraph(attributePaths = {"payer", "payee"})
    List<Payment> findByExchangeRequestIdOrderByIdAsc(Long exchangeRequestId);

    long countByStatus(PaymentStatus status);

    /** Locks one payment while its money is moved into a wallet, so two workers cannot credit it twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"payer", "payee", "exchangeRequest", "exchangeRequest.item"})
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> lockById(@Param("id") Long id);

    /** Payments whose money is waiting to be credited to a wallet, oldest first. */
    @Query("select p.id from Payment p where p.status in :statuses order by p.id")
    List<Long> findIdsByStatusIn(@Param("statuses") Collection<PaymentStatus> statuses);

    /** Money still held in escrow for a user, by status (paid, waiting for release or refund). */
    @Modifying
    @Query("""
            update Payment p set p.status = com.campusflow.payment.entity.PaymentStatus.EXPIRED, p.closedAt = :now
            where p.status = com.campusflow.payment.entity.PaymentStatus.PENDING and p.expiresAt < :now
            """)
    int expirePending(@Param("now") Instant now);
}
