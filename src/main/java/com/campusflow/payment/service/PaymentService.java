package com.campusflow.payment.service;

import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.exchange.event.ExchangeEventType;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.payment.event.PaymentEvent;
import java.math.BigDecimal;
import org.springframework.context.ApplicationEventPublisher;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemType;
import com.campusflow.payment.dto.PaymentResponse;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;
import com.campusflow.payment.entity.PaymentStatus;
import com.campusflow.payment.gateway.GatewayReceipt;
import com.campusflow.payment.gateway.PaymentGateway;
import com.campusflow.payment.repository.PaymentRepository;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * <p>
 * Two providers: the simulator (no money; release and refund happen instantly) and payOS (real
 * money in the platform's bank account; release and refund wait for an admin to pay out).
 */
@Slf4j
@Service
public class PaymentService {

    /** How long the buyer has to finish on the gateway page. */
    static final Duration PAYMENT_WINDOW = Duration.ofMinutes(15);
    private static final Set<PaymentStatus> LIVE = EnumSet.of(PaymentStatus.PENDING, PaymentStatus.PAID);
    /** Money has been recorded for these; a second report of the same transfer changes nothing. */
    private static final Set<PaymentStatus> MONEY_RECORDED = EnumSet.of(PaymentStatus.PAID,
            PaymentStatus.RELEASE_PENDING, PaymentStatus.SETTLED, PaymentStatus.REFUND_PENDING, PaymentStatus.REFUNDED);
    private static final char[] REF_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    /** payOS order codes: 15 digits, well inside JavaScript's safe-integer range. */
    private static final long ORDER_CODE_MIN = 100_000_000_000_000L;
    private static final long ORDER_CODE_SPAN = 900_000_000_000_000L;

    private final PaymentRepository paymentRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final ExchangeService exchangeService;
    private final ApplicationEventPublisher events;
    private final Map<PaymentProvider, PaymentGateway> gateways = new EnumMap<>(PaymentProvider.class);
    private final PaymentProvider activeProvider;
    private final boolean mockEnabled;
    private final SecureRandom random = new SecureRandom();

    public PaymentService(PaymentRepository paymentRepository, ExchangeRequestRepository exchangeRepository,
            ExchangeService exchangeService, ApplicationEventPublisher events, List<PaymentGateway> gateways,
            @Value("${app.payment.provider:mock}") String provider,
            @Value("${app.payment.mock-enabled}") boolean mockEnabled) {
        this.paymentRepository = paymentRepository;
        this.exchangeRepository = exchangeRepository;
        this.exchangeService = exchangeService;
        this.events = events;
        gateways.forEach(gateway -> this.gateways.put(gateway.provider(), gateway));
        this.activeProvider = PaymentProvider.valueOf(provider.trim().toUpperCase(Locale.ROOT));
        this.mockEnabled = mockEnabled;
        if (!this.gateways.containsKey(activeProvider)) {
            throw new IllegalStateException("No payment gateway for provider " + activeProvider);
        }
        log.info("Online payments go through {}", activeProvider);
    }

    /**
     * The buyer starts paying for an accepted SALE deal. An unfinished attempt is reused, so
     * pressing "pay" twice never creates two charges.
     */
    @Transactional
    public PaymentResponse start(Long userId, Long exchangeRequestId) {
        ExchangeRequest exchange = exchangeRepository.findWithDetailsById(exchangeRequestId)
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
        BigDecimal amount = exchange.amountDue();
        Instant now = Instant.now();
        List<Payment> live = paymentRepository.findByExchangeRequestIdAndStatusIn(exchangeRequestId, LIVE);
        if (live.stream().anyMatch(payment -> payment.getStatus() == PaymentStatus.PAID)) {
            throw ApiException.conflict("This deal is already paid");
        }
        Optional<Payment> unfinished = live.stream()
                .filter(payment -> payment.getExpiresAt().isAfter(now) && payment.getProvider() == activeProvider
                        // A changed shipping fee needs a new attempt with the new amount
                        && payment.getAmount().compareTo(amount) == 0)
                .findFirst();
        if (unfinished.isPresent()) {
            return toResponse(unfinished.get(), userId);
        }
        for (Payment stale : live) {
            stale.close(PaymentStatus.EXPIRED, now);
            gatewayOf(stale).cancel(stale);
        }
        PaymentGateway gateway = gateways.get(activeProvider);
        Payment payment = Payment.builder()
                .exchangeRequest(exchange)
                .payer(exchange.getRequester())
                .payee(item.getOwner())
                .amount(amount)
                .provider(activeProvider)
                .txnRef(newTxnRef())
                .orderCode(activeProvider == PaymentProvider.MOCK ? null : newOrderCode())
                .expiresAt(now.plus(PAYMENT_WINDOW))
                .build();
        // Registered with the provider before saving: if the provider refuses, nothing is stored
        gateway.open(payment);
        paymentRepository.save(payment);
        log.info("Payment {} started for exchange {} ({} VND, {})", payment.getTxnRef(), exchangeRequestId,
                payment.getAmount(), activeProvider);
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
     * The simulated bank page reports the buyer's choice. Real providers report through their
     * signed webhook instead ({@link #recordReceipt}).
     */
    @Transactional
    public PaymentResponse completeMock(Long userId, String txnRef, boolean success) {
        Payment payment = loadForParticipant(userId, txnRef);
        if (!mockEnabled || payment.getProvider() != PaymentProvider.MOCK) {
            throw ApiException.notFound("Payment simulator is disabled");
        }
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
            payment.setPaidAt(now);
            payment.setPaidAmount(payment.getAmount());
            markPaid(payment);
        } else {
            payment.close(PaymentStatus.FAILED, now);
        }
        log.info("Payment {} {}", txnRef, payment.getStatus());
        return toResponse(payment, userId);
    }

    /**
     * The buyer is back from the provider's page (or presses "Tôi đã chuyển khoản"): ask the
     * provider directly, so a payment is recognised even if the webhook is late or not set up.
     */
    @Transactional
    public PaymentResponse check(Long userId, String txnRef) {
        Payment payment = loadForParticipant(userId, txnRef);
        if (payment.getProvider() != PaymentProvider.MOCK && !MONEY_RECORDED.contains(payment.getStatus())) {
            gatewayOf(payment).lookup(payment).ifPresent(receipt -> recordReceipt(payment, receipt));
        }
        return toResponse(payment, userId);
    }

    /**
     * payOS confirmed money for an order (signature already verified). Unknown order codes are
     * ignored: payOS sends a sample order when the webhook URL is registered.
     */
    @Transactional
    public void recordGatewayPayment(long orderCode, GatewayReceipt receipt) {
        paymentRepository.findByOrderCode(orderCode).ifPresentOrElse(
                payment -> recordReceipt(payment, receipt),
                () -> log.info("Gateway reported payment for unknown order {}; ignored", orderCode));
    }

    /**
     * Real money arrived. It is never dropped: whatever the state of the attempt (even expired or
     * failed), the transfer is recorded, and if it cannot pay for a live deal it waits for a refund.
     */
    void recordReceipt(Payment payment, GatewayReceipt receipt) {
        if (MONEY_RECORDED.contains(payment.getStatus())) {
            return;
        }
        Instant now = Instant.now();
        payment.setPaidAt(receipt.paidAt() != null ? receipt.paidAt() : now);
        payment.setPaidAmount(receipt.amount());
        payment.setGatewayReference(receipt.reference());
        boolean dealActive = payment.getExchangeRequest().getStatus() == ExchangeStatus.ACCEPTED;
        boolean alreadyPaid = paymentRepository
                .findByExchangeRequestIdAndStatusIn(payment.getExchangeRequest().getId(), EnumSet.of(PaymentStatus.PAID))
                .stream().anyMatch(other -> !other.getId().equals(payment.getId()));
        if (receipt.amount() == null || receipt.amount().compareTo(payment.getAmount()) != 0) {
            holdForRefund(payment, "Số tiền nhận được (" + receipt.amount() + ") khác số tiền cần trả");
        } else if (!dealActive) {
            holdForRefund(payment, "Tiền về sau khi giao dịch đã kết thúc");
        } else if (alreadyPaid) {
            holdForRefund(payment, "Giao dịch đã được thanh toán bằng một lần chuyển khác");
        } else {
            payment.setClosedAt(null);
            payment.setNote(null);
            markPaid(payment);
        }
        log.info("Payment {} received {} VND (ref {}): {}", payment.getTxnRef(), receipt.amount(),
                receipt.reference(), payment.getStatus());
    }

    /**
     * Runs inside the exchange transaction: a confirmed hand-over releases a held payment to the
     * seller, a cancelled deal refunds it, and unfinished attempts can no longer be paid. With real
     * money the release or refund is queued for an admin instead of happening here.
     */
    @EventListener
    public void onExchangeEvent(ExchangeEvent event) {
        boolean completed = event.type().completesDeal();
        if (!completed && !event.type().endsWithoutHandover()) {
            return;
        }
        Instant now = Instant.now();
        for (Payment payment : paymentRepository.findByExchangeRequestIdAndStatusIn(event.request().getId(), LIVE)) {
            if (payment.getStatus() == PaymentStatus.PAID) {
                boolean simulated = payment.getProvider() == PaymentProvider.MOCK;
                if (completed) {
                    if (simulated) {
                        payment.close(PaymentStatus.SETTLED, now);
                    } else {
                        payment.setStatus(PaymentStatus.RELEASE_PENDING);
                    }
                } else if (simulated) {
                    payment.close(PaymentStatus.REFUNDED, now);
                } else {
                    holdForRefund(payment, event.type() == ExchangeEventType.RETURNED
                            ? "Người mua trả hàng, người bán đã nhận lại (hoặc không phản hồi trong hạn)"
                            : "Giao dịch bị hủy sau khi người mua đã thanh toán");
                }
                log.info("Payment {} {}", payment.getTxnRef(), payment.getStatus());
            } else {
                payment.close(PaymentStatus.EXPIRED, now);
                gatewayOf(payment).cancel(payment);
            }
        }
    }

    /**
     * Applies a staff decision about a deal to the money held for it, after the deal itself was
     * cancelled or completed: everything back to the buyer, everything to the seller, or a split
     * ({@code refundAmount} to the buyer, the rest to the seller). Money an admin already transferred
     * cannot be taken back here; the returned warning says so.
     *
     * @return a warning for staff, or null when the money was arranged as decided
     */
    @Transactional
    public String applyStaffDecision(Long exchangeId, boolean refundBuyer, BigDecimal refundAmount, String reason) {
        Payment payment = paymentRepository.findByExchangeRequestIdOrderByIdDesc(exchangeId).stream()
                .filter(found -> MONEY_RECORDED.contains(found.getStatus()))
                .findFirst()
                .orElse(null);
        if (payment == null) {
            return null; // nothing was paid online: the decision only concerns the deal
        }
        boolean split = refundAmount != null;
        if (split && (refundAmount.signum() <= 0 || refundAmount.compareTo(payment.received()) >= 0)) {
            throw ApiException.badRequest("The refund part must be more than 0 and less than what the buyer paid ("
                    + payment.received() + ")");
        }
        Instant now = Instant.now();
        PaymentStatus status = payment.getStatus();
        if (status == PaymentStatus.SETTLED || status == PaymentStatus.REFUNDED) {
            if (payment.getProvider() != PaymentProvider.MOCK) {
                return "The money was already transferred (" + status + "); settle any difference outside the app";
            }
            // Simulator: no real money, so the decision is simply recorded
            payment.setRefundAmount(split ? refundAmount : null);
            payment.close(refundBuyer || split ? PaymentStatus.REFUNDED : PaymentStatus.SETTLED, now);
            return null;
        }
        if (!refundBuyer && !split) {
            if (status == PaymentStatus.REFUND_PENDING && payment.getExchangeRequest().getStatus() == ExchangeStatus.COMPLETED) {
                payment.setStatus(PaymentStatus.RELEASE_PENDING);
                payment.setNote(null);
            }
            return null;
        }
        if (!split && status == PaymentStatus.REFUND_PENDING) {
            return null; // the cancelled deal already queued the full refund
        }
        payment.setRefundAmount(split ? refundAmount : null);
        if (payment.getProvider() == PaymentProvider.MOCK) {
            payment.close(PaymentStatus.REFUNDED, now);
            return null;
        }
        holdForRefund(payment, split
                ? "Ban quản trị chia tiền: hoàn " + refundAmount + " cho người mua, phần còn lại cho người bán. " + reason
                : "Ban quản trị quyết định hoàn tiền. " + reason);
        return null;
    }

    /** Nightly: attempts nobody finished are closed. */
    @Transactional
    public int expireAbandoned(Instant now) {
        return paymentRepository.expirePending(now);
    }

    /** The money is held for the deal: the deal learns it was paid and the seller is told. */
    private void markPaid(Payment payment) {
        payment.setStatus(PaymentStatus.PAID);
        exchangeService.recordPayment(payment.getExchangeRequest().getId(), payment.getPaidAt());
        events.publishEvent(new PaymentEvent(payment, PaymentEvent.Type.RECEIVED));
    }

    private void holdForRefund(Payment payment, String reason) {
        payment.setStatus(PaymentStatus.REFUND_PENDING);
        payment.setNote(reason.length() > 255 ? reason.substring(0, 255) : reason);
        payment.setClosedAt(null);
        log.warn("Payment {} needs a refund: {}", payment.getTxnRef(), reason);
        events.publishEvent(new PaymentEvent(payment, PaymentEvent.Type.REFUND_PENDING));
    }

    private PaymentGateway gatewayOf(Payment payment) {
        PaymentGateway gateway = gateways.get(payment.getProvider());
        if (gateway == null) {
            throw new IllegalStateException("No payment gateway for provider " + payment.getProvider());
        }
        return gateway;
    }

    private Payment loadForParticipant(Long userId, String txnRef) {
        return paymentRepository.findByTxnRef(txnRef)
                .filter(payment -> payment.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Payment not found"));
    }

    private PaymentResponse toResponse(Payment payment, Long viewerId) {
        return PaymentResponse.from(payment, viewerId);
    }

    /** "CF" + 18 random characters (no 0/O/1/I): unguessable and easy to read out to support. */
    private String newTxnRef() {
        StringBuilder ref = new StringBuilder("CF");
        for (int i = 0; i < 18; i++) {
            ref.append(REF_ALPHABET[random.nextInt(REF_ALPHABET.length)]);
        }
        return ref.toString();
    }

    /** A random 15-digit order code not used before (payOS rejects a reused code). */
    private long newOrderCode() {
        long code;
        do {
            code = ORDER_CODE_MIN + Math.floorMod(random.nextLong(), ORDER_CODE_SPAN);
        } while (paymentRepository.existsByOrderCode(code));
        return code;
    }
}
