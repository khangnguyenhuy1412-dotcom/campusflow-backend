package com.campusflow.wallet;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentStatus;
import com.campusflow.payment.event.PaymentEvent;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.support.entity.TicketStatus;
import com.campusflow.support.repository.SupportTicketRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves settled escrow money into wallets, replacing the admin's transfer per order:
 * <ul>
 *   <li>{@code REFUND_PENDING}: the buyer's part goes to the buyer's wallet;</li>
 *   <li>{@code RELEASE_PENDING}: the seller's part goes to the seller's wallet, but only once no
 *       problem report about the deal is open (staff may still decide to refund).</li>
 * </ul>
 * It runs right after the deal or payment change is committed, and a short job retries whatever is
 * still waiting (for example after staff close a problem report).
 */
@Slf4j
@Service
public class WalletSettlement {

    static final String SALE = "SALE";
    static final String REFUND = "REFUND";
    /** Written instead of a bank reference: the money went to the CampusFlow wallet. */
    static final String WALLET_REFERENCE = "VI-CAMPUSFLOW";
    private static final Set<PaymentStatus> WAITING = EnumSet.of(PaymentStatus.REFUND_PENDING, PaymentStatus.RELEASE_PENDING);

    private final PaymentRepository payments;
    private final SupportTicketRepository tickets;
    private final WalletService wallet;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate newTransaction;

    public WalletSettlement(PaymentRepository payments, SupportTicketRepository tickets, WalletService wallet,
            AuditService audit, ApplicationEventPublisher events, PlatformTransactionManager transactions) {
        this.payments = payments;
        this.tickets = tickets;
        this.wallet = wallet;
        this.audit = audit;
        this.events = events;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onExchange(ExchangeEvent event) {
        if (event.type().completesDeal() || event.type().endsWithoutHandover()) {
            payments.findByExchangeRequestIdOrderByIdDesc(event.request().getId()).stream()
                    .filter(payment -> WAITING.contains(payment.getStatus()))
                    .forEach(payment -> settleQuietly(payment.getId()));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPayment(PaymentEvent event) {
        if (event.type() == PaymentEvent.Type.REFUND_PENDING) {
            settleQuietly(event.payment().getId());
        }
    }

    /** Safety net: credits whatever is still waiting, e.g. a seller payout whose problem report was just closed. */
    @Scheduled(fixedDelayString = "${app.wallet.settle-every:PT15S}", initialDelayString = "${app.wallet.settle-every:PT15S}")
    @SchedulerLock(name = "wallet-settlement", lockAtMostFor = "PT2M")
    public void settleWaiting() {
        payments.findIdsByStatusIn(WAITING).forEach(this::settleQuietly);
    }

    /** One payment in its own transaction; a failure is logged and retried by the next run. */
    public void settleQuietly(Long paymentId) {
        try {
            newTransaction.executeWithoutResult(status -> settle(paymentId));
        } catch (RuntimeException ex) {
            log.error("Could not move payment {} into a wallet; will retry", paymentId, ex);
        }
    }

    private void settle(Long paymentId) {
        Payment payment = payments.lockById(paymentId).orElse(null);
        if (payment == null) {
            return;
        }
        Instant now = Instant.now();
        if (payment.getStatus() == PaymentStatus.REFUND_PENDING) {
            long refund = vnd(payment.refundDue());
            wallet.credit(payment.getPayer().getId(), payment.getId(), REFUND, refund,
                    "Hoàn tiền " + payment.getTxnRef() + " - " + payment.getExchangeRequest().getItem().getTitle());
            payment.setPayoutAccount("Ví CampusFlow");
            payment.setRefundReference(WALLET_REFERENCE);
            payment.setRefundedAt(now);
            boolean split = payment.getRefundAmount() != null && payment.payoutDue().signum() > 0;
            if (split) {
                payment.setStatus(PaymentStatus.RELEASE_PENDING); // the seller's part follows below
            } else {
                payment.close(PaymentStatus.REFUNDED, now);
            }
            audit.record(null, AuditAction.PAYMENT_REFUNDED, "PAYMENT", payment.getId(),
                    payment.getTxnRef() + ": " + refund + " VND to the buyer's wallet");
            events.publishEvent(new PaymentEvent(payment, PaymentEvent.Type.REFUND_SENT));
        }
        if (payment.getStatus() == PaymentStatus.RELEASE_PENDING) {
            long open = tickets.countByRelatedExchangeIdAndStatus(payment.getExchangeRequest().getId(), TicketStatus.OPEN);
            if (open > 0) {
                return; // held until staff settle the problem
            }
            long payout = vnd(payment.payoutDue());
            wallet.credit(payment.getPayee().getId(), payment.getId(), SALE, payout,
                    "Tiền bán " + payment.getTxnRef() + " - " + payment.getExchangeRequest().getItem().getTitle());
            payment.setPayoutAccount("Ví CampusFlow");
            payment.setPayoutReference(WALLET_REFERENCE);
            payment.setPayoutAt(now);
            payment.close(PaymentStatus.SETTLED, now);
            audit.record(null, AuditAction.PAYMENT_RELEASED, "PAYMENT", payment.getId(),
                    payment.getTxnRef() + ": " + payout + " VND to the seller's wallet");
            events.publishEvent(new PaymentEvent(payment, PaymentEvent.Type.PAYOUT_SENT));
        }
        log.info("Payment {} moved to wallets ({})", payment.getTxnRef(), payment.getStatus());
    }

    /** Amounts are whole đồng. */
    private static long vnd(BigDecimal amount) {
        return amount == null ? 0 : amount.setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
