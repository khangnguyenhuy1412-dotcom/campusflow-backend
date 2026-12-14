package com.campusflow.support.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.dispute.service.DisputeService;
import com.campusflow.exchange.dto.StaffDealDecisionRequest;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.moderation.service.AccountBanService;
import com.campusflow.moderation.service.ModerationService;
import com.campusflow.payment.service.PaymentService;
import com.campusflow.support.dto.CaseDecisionRequest;
import com.campusflow.support.dto.CaseDecisionRequest.Outcome;
import com.campusflow.support.dto.CaseDecisionRequest.Sanction;
import com.campusflow.support.dto.CaseDecisionResponse;
import com.campusflow.support.entity.SupportTicket;
import com.campusflow.support.entity.TicketStatus;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.trust.service.TrustService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settles a reported deal in one step. Staff pick who gets the money (or a split), what happens to
 * each side and whether the listing goes; the deal, the held money, an open complaint, sanctions,
 * notifications and the audit log all follow from that one decision. Nobody decides a deal they
 * take part in.
 */
@Service
@RequiredArgsConstructor
public class CaseService {

    private final ExchangeRequestRepository exchangeRepository;
    private final ExchangeService exchangeService;
    private final PaymentService paymentService;
    private final DisputeRepository disputeRepository;
    private final DisputeService disputeService;
    private final TrustService trustService;
    private final AccountBanService accountBanService;
    private final ModerationService moderationService;
    private final SupportTicketRepository ticketRepository;
    private final SupportService supportService;
    private final AuditService auditService;

    @Transactional
    public CaseDecisionResponse decide(Long staffId, Long exchangeId, CaseDecisionRequest request) {
        ExchangeRequest deal = exchangeRepository.findWithDetailsById(exchangeId)
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
        if (deal.isParticipant(staffId)) {
            throw ApiException.forbidden("You cannot decide a deal you take part in");
        }
        if (request.outcome() == Outcome.SPLIT && request.refundAmount() == null) {
            throw ApiException.badRequest("Enter the part refunded to the buyer");
        }
        if (deal.getStatus() == ExchangeStatus.PENDING || deal.getStatus() == ExchangeStatus.REJECTED) {
            throw ApiException.conflict("This request never became a deal; there is nothing to decide");
        }
        if (deal.getStatus() == ExchangeStatus.CANCELLED && request.outcome() != Outcome.REFUND_BUYER) {
            throw ApiException.conflict("A cancelled deal can only end with a refund to the buyer");
        }
        String reason = request.reason().strip();
        boolean refundBuyer = request.outcome() == Outcome.REFUND_BUYER;
        List<String> warnings = new ArrayList<>();

        // 1. The deal: an open one is cancelled (refund) or completed (payout or split)
        if (deal.getStatus() == ExchangeStatus.ACCEPTED) {
            exchangeService.decideByStaff(staffId, exchangeId, refundBuyer
                    ? StaffDealDecisionRequest.Outcome.REFUND_BUYER : StaffDealDecisionRequest.Outcome.RELEASE_TO_SELLER, reason);
        }
        // 2. The money held for it
        String moneyWarning = paymentService.applyStaffDecision(exchangeId, refundBuyer,
                request.outcome() == Outcome.SPLIT ? request.refundAmount() : null, reason);
        if (moneyWarning != null) {
            warnings.add(moneyWarning);
        }
        // 3. An open complaint about the completed deal is decided with it
        disputeRepository.findByExchangeRequestId(exchangeId)
                .filter(dispute -> dispute.isOpen())
                .ifPresent(dispute -> disputeService.resolve(staffId, dispute.getId(),
                        request.outcome() != Outcome.RELEASE_TO_SELLER, reason));
        // 4. Each side
        sanction(staffId, deal.getRequester().getId(), deal, request.buyerSanction(), reason);
        sanction(staffId, deal.getOwner().getId(), deal, request.sellerSanction(), reason);
        // 5. The listing
        if (request.removesItem()) {
            moderationService.removeItem(staffId, deal.getItem().getId(), reason);
        }
        // 6. Tell both sides in their conversations and close them
        if (request.closesTickets()) {
            String message = "Kết luận của ban quản trị: " + outcomeText(request) + ". " + reason;
            for (SupportTicket ticket : ticketRepository.findByRelatedExchangeIdOrderByIdAsc(exchangeId)) {
                if (ticket.getStatus() == TicketStatus.OPEN) {
                    supportService.sendAsStaff(staffId, ticket.getId(), message);
                    supportService.closeByStaff(ticket.getId());
                }
            }
        }
        auditService.record(staffId, AuditAction.CASE_DECIDED, "EXCHANGE", exchangeId,
                request.outcome() + (request.refundAmount() != null ? " " + request.refundAmount() : "")
                        + "; buyer " + nameOf(request.buyerSanction()) + "; seller " + nameOf(request.sellerSanction())
                        + (request.removesItem() ? "; item removed" : "") + ": " + reason);
        return new CaseDecisionResponse(supportService.dealForStaff(exchangeId), warnings);
    }

    private void sanction(Long staffId, Long userId, ExchangeRequest deal, Sanction sanction, String reason) {
        if (sanction == null || sanction == Sanction.NONE) {
            return;
        }
        switch (sanction) {
            case WARNING -> trustService.warn(staffId, userId, deal, reason);
            case STRIKE -> trustService.strikeByStaff(staffId, userId, deal, reason);
            case BLOCK_7_DAYS -> trustService.blockTrading(staffId, userId, deal, 7, reason);
            case BAN -> accountBanService.ban(staffId, userId, reason);
            default -> throw new IllegalStateException("Unknown sanction " + sanction);
        }
    }

    private static String outcomeText(CaseDecisionRequest request) {
        return switch (request.outcome()) {
            case REFUND_BUYER -> "hoàn tiền cho người mua";
            case RELEASE_TO_SELLER -> "chuyển tiền cho người bán";
            case SPLIT -> "hoàn " + String.format(Locale.ROOT, "%,d", request.refundAmount().longValue()).replace(',', '.')
                    + "đ cho người mua, phần còn lại cho người bán";
        };
    }

    private static String nameOf(Sanction sanction) {
        return sanction == null ? "NONE" : sanction.name();
    }
}
