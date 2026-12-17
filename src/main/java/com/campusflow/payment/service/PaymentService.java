package com.campusflow.payment.service;

import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.exchange.event.ExchangeEventType;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemType;
import com.campusflow.payment.dto.PaymentResponse;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentStatus;
import com.campusflow.payment.gateway.PaymentGateway;
import com.campusflow.payment.repository.PaymentRepository;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Online payment for SALE deals, escrow style: the buyer pays after the seller accepted, the money
 * is held while they meet, released to the seller when the hand-over is confirmed and refunded if
 * the deal is cancelled. Paying online is optional; cash at the meetup still works.
 */
@Slf4j
@Service
public class PaymentService {

    /** How long the buyer has to finish on the gateway page. */
    static final Duration PAYMENT_WINDOW = Duration.ofMinutes(15);
    private static final Set<PaymentStatus> LIVE = EnumSet.of(PaymentStatus.PENDING, PaymentStatus.PAID);
    private static final Set<ExchangeEventType> DEAL_ENDED_WITHOUT_HANDOVER = EnumSet.of(
            ExchangeEventType.CANCELLED, ExchangeEventType.AUTO_CANCELLED, ExchangeEventType.ITEM_REMOVED);
    private static final char[] REF_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final PaymentRepository paymentRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final PaymentGateway gateway;
    private final boolean mockEnabled;
    private final SecureRandom random = new SecureRandom();

    public PaymentService(PaymentRepository paymentRepository, ExchangeRequestRepository exchangeRepository,
            PaymentGateway gateway, @Value("${app.payment.mock-enabled}") boolean mockEnabled) {
        this.paymentRepository = paymentRepository;
        this.exchangeRepository = exchangeRepository;
        this.gateway = gateway;
        this.mockEnabled = mockEnabled;
    }

    /**
     * The buyer starts paying for an accepted SALE deal. An unfinished attempt is reused, so
     * pressing "pay" twice never creates two charges.
     */
    @Transactional
    public PaymentResponse start(Long userId, Long exchangeRequestId) {
        ExchangeRequest exchange = exchangeRepository.lockForPayment(exchangeRequestId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
        if (!exchange.isRequester(userId)) {
            throw ApiException.forbidden("Only the buyer pays");
        }
        Item item = exchange.getItem();
        if (item.getItemType() != ItemType.SALE || item.getPrice() == null || item.getPrice().signum() <= 0) {
            throw ApiException.badRequest("Only paid listings can be paid online");
        }
        if (exchange.getStatus() != ExchangeStatus.ACCEPTED) {
            throw ApiException.conflict("You can pay once the seller has accepted your request");
        }
        Instant now = Instant.now();
        List<Payment> live = paymentRepository.findByExchangeRequestIdAndStatusIn(exchangeRequestId, LIVE);
        if (live.stream().anyMatch(payment -> payment.getStatus() == PaymentStatus.PAID)) {
            throw ApiException.conflict("This deal is already paid");
        }
        Optional<Payment> unfinished = live.stream().filter(payment -> payment.getExpiresAt().isAfter(now)).findFirst();
        if (unfinished.isPresent()) {
            return toResponse(unfinished.get(), userId);
        }
        live.forEach(stale -> stale.close(PaymentStatus.EXPIRED, now));
        Payment payment = paymentRepository.save(Payment.builder()
                .exchangeRequest(exchange)
                .payer(exchange.getRequester())
                .payee(item.getOwner())
                .amount(exchange.getAgreedPrice() != null ? exchange.getAgreedPrice() : item.getPrice())
                .provider(gateway.provider())
                .txnRef(newTxnRef())
                .expiresAt(now.plus(PAYMENT_WINDOW))
                .build());
        log.info("Payment {} started for exchange {} ({} VND)", payment.getTxnRef(), exchangeRequestId, payment.getAmount());
        return toResponse(payment, userId);
    }

    /** The latest payment of a deal, for either participant; empty when nobody paid online. */
    @Transactional(readOnly = true)
    public Optional<PaymentResponse> latestFor(Long userId, Long exchangeRequestId) {
        exchangeRepository.findById(exchangeRequestId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
        return paymentRepository.findByExchangeRequestIdOrderByIdDesc(exchangeRequestId).stream()
                .findFirst()
                .map(payment -> toResponse(payment, userId));
    }

    @Transactional(readOnly = true)
    public PaymentResponse get(Long userId, String txnRef) {
        return toResponse(loadForParticipant(userId, txnRef), userId);
    }

    @Transactional(readOnly = true)
    public PageResponse<PaymentResponse> history(Long userId, Integer page, Integer size) {
        return PageResponse.of(paymentRepository.findForUser(userId, PageQuery.of(page, size, Sort.unsorted())),
                payment -> toResponse(payment, userId));
    }

    /**
     * The simulated bank page reports the buyer's choice. With a real gateway this is the signed
     * callback (IPN) instead, verified before anything changes.
     */
    @Transactional
    public PaymentResponse completeMock(Long userId, String txnRef, boolean success) {
        if (!mockEnabled) {
            throw ApiException.notFound("Payment simulator is disabled");
        }
        Payment payment = loadForParticipant(userId, txnRef);
        if (!payment.isPayer(userId)) {
            throw ApiException.forbidden("Only the buyer can pay");
        }
        Instant now = Instant.now();
        if (payment.getStatus() != PaymentStatus.PENDING) {
            throw ApiException.conflict("This payment is already " + payment.getStatus());
        }
        if (!payment.getExpiresAt().isAfter(now)) {
            payment.close(PaymentStatus.EXPIRED, now);
            throw ApiException.conflict("This payment expired; start a new one");
        }
        if (payment.getExchangeRequest().getStatus() != ExchangeStatus.ACCEPTED) {
            // The deal was cancelled while the buyer was on the bank page: nothing is charged
            payment.close(PaymentStatus.FAILED, now);
            throw ApiException.conflict("The deal is no longer active; nothing was charged");
        }
        if (success) {
            payment.setStatus(PaymentStatus.PAID);
            payment.setPaidAt(now);
        } else {
            payment.close(PaymentStatus.FAILED, now);
        }
        log.info("Payment {} {}", txnRef, payment.getStatus());
        return toResponse(payment, userId);
    }

    /**
     * Runs inside the exchange transaction: a confirmed hand-over releases a held payment to the
     * seller, a cancelled deal refunds it, and unfinished attempts can no longer be paid.
     */
    @EventListener
    public void onExchangeEvent(ExchangeEvent event) {
        boolean completed = event.type() == ExchangeEventType.COMPLETED;
        if (!completed && !DEAL_ENDED_WITHOUT_HANDOVER.contains(event.type())) {
            return;
        }
        Instant now = Instant.now();
        for (Payment payment : paymentRepository.findByExchangeRequestIdAndStatusIn(event.request().getId(), LIVE)) {
            if (payment.getStatus() == PaymentStatus.PAID) {
                // This listener runs inside the exchange transaction. A conflict rolls back
                // the manual completion as well, even when the seller saw stale checkout data.
                if (completed && !event.request().isHandoverVerified()) {
                    throw ApiException.conflict("Người mua cần xác nhận bằng mã bàn giao vì tiền đang được giữ.");
                }
                payment.close(completed ? PaymentStatus.SETTLED : PaymentStatus.REFUNDED, now);
                log.info("Payment {} {}", payment.getTxnRef(), payment.getStatus());
            } else {
                payment.close(PaymentStatus.EXPIRED, now);
            }
        }
    }

    /** Nightly: attempts nobody finished are closed. */
    @Transactional
    public int expireAbandoned(Instant now) {
        return paymentRepository.expirePending(now);
    }

    private Payment loadForParticipant(Long userId, String txnRef) {
        return paymentRepository.findByTxnRef(txnRef)
                .filter(payment -> payment.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Payment not found"));
    }

    private PaymentResponse toResponse(Payment payment, Long viewerId) {
        return PaymentResponse.from(payment, viewerId, gateway.checkoutUrl(payment));
    }

    /** "CF" + 18 random characters (no 0/O/1/I): unguessable and easy to read out to support. */
    private String newTxnRef() {
        StringBuilder ref = new StringBuilder("CF");
        for (int i = 0; i < 18; i++) {
            ref.append(REF_ALPHABET[random.nextInt(REF_ALPHABET.length)]);
        }
        return ref.toString();
    }
}
