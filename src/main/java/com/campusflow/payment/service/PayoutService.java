package com.campusflow.payment.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.payment.dto.PayoutAccountRequest;
import com.campusflow.payment.dto.PayoutAccountResponse;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.notification.service.NotificationDraft;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.payment.dto.PayoutQueueEntry;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentStatus;
import com.campusflow.payment.entity.PayoutAccount;
import com.campusflow.payment.event.PaymentEvent;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.payment.repository.PayoutAccountRepository;
import com.campusflow.support.entity.TicketStatus;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Real money held by the platform leaves by hand: an admin transfers it from the platform's bank
 * account to the user's payout account, then records the bank reference here. Refunds go to the
 * buyer, payouts for completed sales to the seller.
 * <p>
 * Safeguards: the account holder is the user's own name; a changed account is only paid to after a
 * cooling-off period; a seller is not paid while a problem about the deal is open; and nobody pays
 * out money for a deal they take part in. Every transfer is written to the audit log.
 */
@Slf4j
@Service
public class PayoutService {

    private final PaymentRepository paymentRepository;
    private final PayoutAccountRepository accountRepository;
    private final SupportTicketRepository ticketRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final Duration coolingOff;
    private final ReportRepository reportRepository;
    private final NotificationService notificationService;

    static final Duration NEW_ACCOUNT = Duration.ofDays(14);
    static final Duration RECENT_BANK_CHANGE = Duration.ofDays(7);
    /** Paid and completed within this time: worth a look (could be two accounts of one person). */
    static final Duration QUICK_COMPLETION = Duration.ofMinutes(30);
    static final BigDecimal LARGE_AMOUNT = BigDecimal.valueOf(5_000_000);

    public PayoutService(PaymentRepository paymentRepository, PayoutAccountRepository accountRepository,
            SupportTicketRepository ticketRepository, UserRepository userRepository, AuditService auditService,
            ApplicationEventPublisher events, ReportRepository reportRepository, NotificationService notificationService,
            @Value("${app.payment.payout-account-cooling-off:0s}") Duration coolingOff) {
        this.reportRepository = reportRepository;
        this.notificationService = notificationService;
        this.paymentRepository = paymentRepository;
        this.accountRepository = accountRepository;
        this.ticketRepository = ticketRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.events = events;
        this.coolingOff = coolingOff;
    }

    // ------------------------------------------------------------------ the user's own account

    @Transactional(readOnly = true)
    public Optional<PayoutAccountResponse> myAccount(Long userId) {
        return accountRepository.findById(userId).map(account -> PayoutAccountResponse.from(account, coolingOff));
    }

    /**
     * Adds or changes the account. Every real change is told to the owner (so a stolen login that
     * redirects their money is noticed) and flagged to admins in the payout queue for a week.
     */
    @Transactional
    public PayoutAccountResponse saveMyAccount(Long userId, PayoutAccountRequest request) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        String bankName = request.bankName().strip().replaceAll("\\s+", " ");
        String number = request.accountNumber().strip();
        String holder = PayoutAccount.holderFor(user.getFullName());
        PayoutAccount account = accountRepository.findById(userId)
                .orElseGet(() -> PayoutAccount.builder().userId(userId).build());
        boolean changed = !bankName.equals(account.getBankName()) || !number.equals(account.getAccountNumber())
                || !holder.equals(account.getAccountHolder());
        if (changed) {
            account.setBankName(bankName);
            account.setAccountNumber(number);
            account.setAccountHolder(holder);
            account.setUpdatedAt(Instant.now());
            accountRepository.save(account);
            log.info("User {} changed their payout account", userId);
            notificationService.create(new NotificationDraft(user, NotificationType.PAYOUT_ACCOUNT_CHANGED,
                    "Tài khoản nhận tiền vừa được cập nhật",
                    "Tiền bán hàng và tiền hoàn sẽ được chuyển vào " + bankName + " " + masked(number)
                            + ". Nếu không phải bạn thay đổi, hãy đổi mật khẩu và liên hệ Hỗ trợ ngay.",
                    null, null, null));
        }
        return PayoutAccountResponse.from(account, coolingOff);
    }

    /** Only the last 4 digits, as in the bank's own notifications. */
    private static String masked(String number) {
        return "****" + number.substring(Math.max(0, number.length() - 4));
    }

    // ------------------------------------------------------------------ admin queue

    /**
     * Refunds to buyers ({@code refund = true}) or payouts to sellers, oldest first. A payout whose deal
     * still has an open problem is left out (see {@link #held}), so it cannot be paid by mistake.
     */
    @Transactional(readOnly = true)
    public List<PayoutQueueEntry> queue(boolean refund) {
        Instant now = Instant.now();
        return paymentRepository.findByStatusOrderByPaidAtAscIdAsc(statusFor(refund)).stream()
                .filter(payment -> refund || openProblems(payment) == 0)
                .map(payment -> toEntry(payment, now, refund))
                .toList();
    }

    /** Payouts to sellers on hold until staff settle a problem about the deal; read-only for the admin. */
    @Transactional(readOnly = true)
    public List<PayoutQueueEntry> held() {
        Instant now = Instant.now();
        return paymentRepository.findByStatusOrderByPaidAtAscIdAsc(PaymentStatus.RELEASE_PENDING).stream()
                .filter(payment -> openProblems(payment) > 0)
                .map(payment -> toEntry(payment, now, false))
                .toList();
    }

    /** How much can be transferred now, for the admin dashboard badge (held payouts are not counted). */
    @Transactional(readOnly = true)
    public long waitingCount() {
        return paymentRepository.countByStatus(PaymentStatus.REFUND_PENDING) + queue(false).size();
    }

    /**
     * The admin transferred the money and records the bank reference: a refund becomes REFUNDED,
     * a payout SETTLED. The recipient is notified.
     */
    @Transactional
    public PayoutQueueEntry markDone(Long adminId, Long paymentId, String reference) {
        Payment payment = paymentRepository.findWithDetailsById(paymentId)
                .orElseThrow(() -> ApiException.notFound("Payment not found"));
        if (payment.getStatus() != PaymentStatus.REFUND_PENDING && payment.getStatus() != PaymentStatus.RELEASE_PENDING) {
            throw ApiException.conflict("This payment is not waiting for a transfer (it is " + payment.getStatus() + ")");
        }
        if (payment.isParticipant(adminId)) {
            throw ApiException.forbidden("You cannot pay out money for a deal you take part in");
        }
        Instant now = Instant.now();
        String blocked = blockedReason(payment, account(payment), openProblems(payment), now);
        if (blocked != null) {
            throw ApiException.conflict(blocked);
        }
        boolean refund = payment.getStatus() == PaymentStatus.REFUND_PENDING;
        PayoutAccount account = account(payment).orElseThrow();
        BigDecimal sent = refund ? payment.refundDue() : payment.payoutDue();
        payment.setPayoutAccount(account.describe());
        payment.setPayoutBy(userRepository.getReferenceById(adminId));
        if (refund) {
            payment.setRefundReference(reference.strip());
            payment.setRefundedAt(now);
            if (payment.getRefundAmount() != null && payment.payoutDue().signum() > 0) {
                // A split: the buyer got their part, the seller's part is next in the payout queue
                payment.setStatus(PaymentStatus.RELEASE_PENDING);
            } else {
                payment.close(PaymentStatus.REFUNDED, now);
            }
        } else {
            payment.setPayoutReference(reference.strip());
            payment.setPayoutAt(now);
            payment.close(PaymentStatus.SETTLED, now);
        }
        auditService.record(adminId, refund ? AuditAction.PAYMENT_REFUNDED : AuditAction.PAYMENT_RELEASED, "PAYMENT",
                payment.getId(), payment.getTxnRef() + ": " + sent + " VND to " + account.describe()
                        + " (ref " + reference.strip() + ")");
        events.publishEvent(new PaymentEvent(payment, refund ? PaymentEvent.Type.REFUND_SENT : PaymentEvent.Type.PAYOUT_SENT));
        log.info("Payment {} {} by admin {}", payment.getTxnRef(), payment.getStatus(), adminId);
        return toEntry(payment, now, refund);
    }

    private PayoutQueueEntry toEntry(Payment payment, Instant now, boolean refund) {
        User recipient = refund ? payment.getPayer() : payment.getPayee();
        Optional<PayoutAccount> account = accountRepository.findById(recipient.getId());
        long problems = openProblems(payment);
        boolean waiting = payment.getStatus() == statusFor(refund);
        return new PayoutQueueEntry(
                payment.getId(),
                payment.getTxnRef(),
                payment.getExchangeRequest().getId(),
                payment.getExchangeRequest().getItem().getTitle(),
                payment.getAmount(),
                payment.getPaidAmount(),
                refund ? payment.refundDue() : payment.payoutDue(),
                payment.getStatus(),
                refund,
                recipient.getId(),
                recipient.getFullName(),
                recipient.getEmail(),
                account.map(found -> PayoutAccountResponse.from(found, coolingOff)).orElse(null),
                account.map(found -> found.getUpdatedAt().plus(coolingOff)).orElse(null),
                payment.getNote(),
                problems,
                waiting ? blockedReason(payment, account, problems, now) : null,
                payment.getPaidAt(),
                payment.getGatewayReference(),
                waiting ? riskFlags(payment, recipient, account, refund, now) : List.of());
    }

    /** Simple warning signs; the admin decides whether they matter for this transfer. */
    private List<String> riskFlags(Payment payment, User recipient, Optional<PayoutAccount> account, boolean refund, Instant now) {
        List<String> flags = new ArrayList<>();
        if (recipient.getCreatedAt() != null && recipient.getCreatedAt().isAfter(now.minus(NEW_ACCOUNT))) {
            flags.add("NEW_ACCOUNT");
        }
        if (account.isPresent() && account.get().getUpdatedAt().isAfter(now.minus(RECENT_BANK_CHANGE))) {
            flags.add("BANK_ACCOUNT_CHANGED_RECENTLY");
        }
        ExchangeRequest deal = payment.getExchangeRequest();
        if (!refund && !deal.isReceiverConfirmed()) {
            flags.add("NOT_CONFIRMED_BY_BUYER");
        }
        if (!refund && payment.getPaidAt() != null && deal.getCompletedAt() != null
                && deal.getCompletedAt().isBefore(payment.getPaidAt().plus(QUICK_COMPLETION))) {
            flags.add("QUICK_COMPLETION");
        }
        if (reportRepository.countByTargetUser_IdAndAutomaticFalseAndStatus(recipient.getId(), ReportStatus.OPEN) > 0) {
            flags.add("OPEN_REPORTS");
        }
        BigDecimal amount = refund ? payment.refundDue() : payment.payoutDue();
        if (amount != null && amount.compareTo(LARGE_AMOUNT) >= 0) {
            flags.add("LARGE_AMOUNT");
        }
        return flags;
    }

    private String blockedReason(Payment payment, Optional<PayoutAccount> account, long openProblems, Instant now) {
        boolean refund = payment.getStatus() == PaymentStatus.REFUND_PENDING;
        if (account.isEmpty()) {
            return refund ? "The buyer has not added a bank account yet" : "The seller has not added a bank account yet";
        }
        User recipient = refund ? payment.getPayer() : payment.getPayee();
        if (!account.get().getAccountHolder().equals(PayoutAccount.holderFor(recipient.getFullName()))) {
            return "The account holder no longer matches the user's name; they must save the account again";
        }
        if (!coolingOff.isZero() && account.get().getUpdatedAt().plus(coolingOff).isAfter(now)) {
            return "The bank account was changed recently; wait until the cooling-off period ends";
        }
        if (!refund && openProblems > 0) {
            return "A problem about this deal is still open; settle it before paying the seller";
        }
        return null;
    }

    /** The account the next transfer goes to: the buyer's while a refund is due, otherwise the seller's. */
    private Optional<PayoutAccount> account(Payment payment) {
        boolean refund = payment.getStatus() == PaymentStatus.REFUND_PENDING;
        return accountRepository.findById(refund ? payment.getPayer().getId() : payment.getPayee().getId());
    }

    private long openProblems(Payment payment) {
        return ticketRepository.countByRelatedExchangeIdAndStatus(payment.getExchangeRequest().getId(), TicketStatus.OPEN);
    }

    private static PaymentStatus statusFor(boolean refund) {
        return refund ? PaymentStatus.REFUND_PENDING : PaymentStatus.RELEASE_PENDING;
    }
}
