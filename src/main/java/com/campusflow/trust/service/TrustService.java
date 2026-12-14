package com.campusflow.trust.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.notification.service.NotificationDraft;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.support.entity.TicketStatus;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.trust.dto.StrikeResponse;
import com.campusflow.trust.dto.TrustSummary;
import com.campusflow.trust.entity.DealStrike;
import com.campusflow.trust.entity.StrikeKind;
import com.campusflow.trust.repository.DealStrikeRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps trading fair for both sides. People who spoil deals (cancel after agreeing, let a deal lapse,
 * or are found acting in bad faith by staff) collect strikes; {@value #STRIKES_FOR_BLOCK} within
 * {@link #STRIKE_WINDOW} block them from trading for {@link #BLOCK_FOR}. New accounts may keep fewer
 * requests open, and each side sees the other's record before committing.
 * <p>
 * A cancellation is not held against someone who reported a problem about the deal first (e.g. the
 * other side never showed up): staff look at those cases instead.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrustService {

    static final int STRIKES_FOR_BLOCK = 3;
    static final Duration STRIKE_WINDOW = Duration.ofDays(30);
    static final Duration BLOCK_FOR = Duration.ofDays(7);
    static final Duration NEW_ACCOUNT_AGE = Duration.ofDays(7);
    static final int MAX_OPEN_REQUESTS = 5;
    static final int MAX_OPEN_REQUESTS_NEW_ACCOUNT = 2;
    private static final DateTimeFormatter UNTIL = DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final DealStrikeRepository strikeRepository;
    private final UserRepository userRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final SupportTicketRepository ticketRepository;
    private final NotificationService notificationService;

    // ------------------------------------------------------------------ checks used by other modules

    /** Refuses trading actions while the user is blocked. */
    @Transactional(readOnly = true)
    public void requireCanTrade(Long userId) {
        Instant until = userRepository.findById(userId).map(User::getTradingBlockedUntil).orElse(null);
        if (until != null && until.isAfter(Instant.now())) {
            throw ApiException.forbidden("You cannot trade until " + until
                    + " because several of your deals were spoiled; contact support if this is a mistake");
        }
    }

    /** How many requests the user may have waiting for an answer at the same time. */
    @Transactional(readOnly = true)
    public int maxOpenRequests(Long userId) {
        return isNewAccount(userId) ? MAX_OPEN_REQUESTS_NEW_ACCOUNT : MAX_OPEN_REQUESTS;
    }

    @Transactional(readOnly = true)
    public TrustSummary summary(Long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        Instant now = Instant.now();
        Instant blocked = user.getTradingBlockedUntil() != null && user.getTradingBlockedUntil().isAfter(now)
                ? user.getTradingBlockedUntil() : null;
        return new TrustSummary(
                exchangeRepository.countCompletedFor(userId),
                strikeRepository.countByUserIdAndCountsTrueAndPardonedAtIsNullAndCreatedAtAfter(userId, now.minus(STRIKE_WINDOW)),
                strikeRepository.countByUserIdAndKindInAndPardonedAtIsNull(userId,
                        EnumSet.of(StrikeKind.BUYER_CANCELLED_AFTER_ACCEPT, StrikeKind.SELLER_CANCELLED_AFTER_ACCEPT)),
                strikeRepository.countByUserIdAndKindInAndPardonedAtIsNull(userId, EnumSet.of(StrikeKind.WARNING)),
                user.getCreatedAt(),
                isNewAccount(user),
                blocked);
    }

    /** The other side's record, for a participant of the deal. */
    @Transactional(readOnly = true)
    public TrustSummary counterpartSummary(Long userId, Long exchangeId) {
        ExchangeRequest deal = exchangeRepository.findWithDetailsById(exchangeId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
        return summary(deal.counterpartOf(userId).getId());
    }

    // ------------------------------------------------------------------ automatic strikes

    /** Runs inside the exchange transaction, so a strike is rolled back with the action that caused it. */
    @EventListener
    public void onExchangeEvent(ExchangeEvent event) {
        ExchangeRequest deal = event.request();
        switch (event.type()) {
            case CANCELLED -> {
                if (deal.getAcceptedAt() == null || event.actorId() == null) {
                    return; // withdrawing a request nobody accepted yet costs nothing
                }
                boolean byBuyer = deal.isRequester(event.actorId());
                User actor = byBuyer ? deal.getRequester() : deal.getOwner();
                if (hasOpenProblem(actor.getId(), deal.getId())) {
                    return; // they told the team what went wrong first; staff decide
                }
                record(actor, deal, byBuyer ? StrikeKind.BUYER_CANCELLED_AFTER_ACCEPT : StrikeKind.SELLER_CANCELLED_AFTER_ACCEPT,
                        byBuyer ? "Hủy sau khi người bán đã chấp nhận" : "Hủy sau khi đã chấp nhận yêu cầu", null);
            }
            case PAYMENT_OVERDUE -> record(deal.getRequester(), deal, StrikeKind.PAYMENT_OVERDUE,
                    "Không thanh toán trong hạn sau khi được chấp nhận", null);
            case SHIP_OVERDUE -> record(deal.getOwner(), deal, StrikeKind.SHIP_OVERDUE,
                    "Không gửi hàng trong hạn sau khi người mua đã thanh toán", null);
            default -> {
                // other events say nothing about reliability
            }
        }
    }

    // ------------------------------------------------------------------ staff decisions

    /** Staff confirmed bad behaviour (no-show, bad faith, false complaint...). */
    @Transactional
    public void strikeByStaff(Long staffId, Long userId, ExchangeRequest deal, String note) {
        record(userRepository.getReferenceById(userId), deal, StrikeKind.STAFF_CONFIRMED, note,
                userRepository.getReferenceById(staffId));
    }

    @Transactional
    public void warn(Long staffId, Long userId, ExchangeRequest deal, String note) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        strikeRepository.save(DealStrike.builder().user(user).exchangeRequest(deal).kind(StrikeKind.WARNING).counts(false)
                .note(note).createdBy(userRepository.getReferenceById(staffId)).build());
        notificationService.create(new NotificationDraft(user, NotificationType.ACCOUNT_WARNING,
                "Cảnh cáo từ ban quản trị",
                note + ". Nếu tái phạm, tài khoản có thể bị tạm khóa giao dịch.",
                null, deal == null ? null : deal.getItem(), deal));
    }

    /** Blocks trading for the given number of days (on top of any longer block). */
    @Transactional
    public void blockTrading(Long staffId, Long userId, ExchangeRequest deal, int days, String note) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        record(user, deal, StrikeKind.STAFF_CONFIRMED, note, userRepository.getReferenceById(staffId));
        extendBlock(user, Instant.now().plus(Duration.ofDays(days)), note, deal);
    }

    @Transactional(readOnly = true)
    public List<StrikeResponse> strikesOf(Long userId) {
        return strikeRepository.findByUserIdOrderByIdDesc(userId).stream().map(StrikeResponse::from).toList();
    }

    /** Staff take back a strike recorded by mistake; a block it caused is lifted if no longer deserved. */
    @Transactional
    public StrikeResponse pardon(Long staffId, Long strikeId) {
        DealStrike strike = strikeRepository.findById(strikeId).orElseThrow(() -> ApiException.notFound("Strike not found"));
        if (strike.getUser().getId().equals(staffId)) {
            throw ApiException.forbidden("You cannot pardon your own strike");
        }
        if (strike.getPardonedAt() == null) {
            strike.setPardonedAt(Instant.now());
            strike.setPardonedBy(userRepository.getReferenceById(staffId));
            User user = strike.getUser();
            long active = strikeRepository.countByUserIdAndCountsTrueAndPardonedAtIsNullAndCreatedAtAfter(user.getId(),
                    Instant.now().minus(STRIKE_WINDOW));
            if (active < STRIKES_FOR_BLOCK && user.getTradingBlockedUntil() != null) {
                user.setTradingBlockedUntil(null);
            }
        }
        return StrikeResponse.from(strike);
    }

    // ------------------------------------------------------------------ helpers

    private void record(User user, ExchangeRequest deal, StrikeKind kind, String note, User staff) {
        if (deal != null && staff == null && strikeRepository.existsByUserIdAndExchangeRequestIdAndKind(user.getId(), deal.getId(), kind)) {
            return;
        }
        strikeRepository.save(DealStrike.builder().user(user).exchangeRequest(deal).kind(kind).note(note).createdBy(staff).build());
        long active = strikeRepository.countByUserIdAndCountsTrueAndPardonedAtIsNullAndCreatedAtAfter(user.getId(),
                Instant.now().minus(STRIKE_WINDOW));
        log.info("Strike {} for user {} ({} in the last {} days)", kind, user.getId(), active, STRIKE_WINDOW.toDays());
        User recipient = userRepository.findById(user.getId()).orElseThrow();
        if (active >= STRIKES_FOR_BLOCK) {
            extendBlock(recipient, Instant.now().plus(BLOCK_FOR), note, deal);
        } else {
            notificationService.create(new NotificationDraft(recipient, NotificationType.DEAL_STRIKE,
                    "Bạn bị ghi nhận 1 lượt bùng (" + active + "/" + STRIKES_FOR_BLOCK + ")",
                    note + ". Đủ " + STRIKES_FOR_BLOCK + " lượt trong 30 ngày, bạn sẽ bị tạm khóa giao dịch "
                            + BLOCK_FOR.toDays() + " ngày. Nếu có nhầm lẫn, hãy liên hệ hỗ trợ.",
                    null, deal == null ? null : deal.getItem(), deal));
        }
    }

    private void extendBlock(User user, Instant until, String note, ExchangeRequest deal) {
        if (user.getTradingBlockedUntil() == null || user.getTradingBlockedUntil().isBefore(until)) {
            user.setTradingBlockedUntil(until);
        }
        notificationService.create(new NotificationDraft(user, NotificationType.DEAL_STRIKE,
                "Tài khoản bị tạm khóa giao dịch",
                note + ". Bạn không thể gửi yêu cầu, chấp nhận giao dịch hay đăng tin đến "
                        + UNTIL.format(user.getTradingBlockedUntil()) + ". Nếu có nhầm lẫn, hãy liên hệ hỗ trợ.",
                null, deal == null ? null : deal.getItem(), deal));
    }

    private boolean hasOpenProblem(Long userId, Long exchangeId) {
        return ticketRepository.findFirstByUserIdAndRelatedExchangeIdAndStatusOrderByIdDesc(userId, exchangeId,
                TicketStatus.OPEN).isPresent();
    }

    private boolean isNewAccount(Long userId) {
        return userRepository.findById(userId).map(this::isNewAccount).orElse(true);
    }

    private boolean isNewAccount(User user) {
        boolean young = user.getCreatedAt() == null || user.getCreatedAt().isAfter(Instant.now().minus(NEW_ACCOUNT_AGE));
        return young || exchangeRepository.countCompletedFor(user.getId()) == 0;
    }
}
