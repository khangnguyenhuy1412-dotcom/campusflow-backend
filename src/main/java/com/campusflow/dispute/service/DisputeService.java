package com.campusflow.dispute.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.chat.repository.ConversationRepository;
import com.campusflow.chat.repository.MessageRepository;
import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.dto.DisputeDtos.DealChatMessage;
import com.campusflow.dispute.dto.DisputeDtos.DisputeResponse;
import com.campusflow.dispute.dto.DisputeDtos.EvidenceResponse;
import com.campusflow.dispute.dto.DisputeDtos.OpenDisputeRequest;
import com.campusflow.dispute.entity.Dispute;
import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.entity.EvidenceFile;
import com.campusflow.dispute.event.DisputeResolvedEvent;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.dispute.repository.EvidenceFileRepository;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.item.entity.ItemType;
import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.event.StaffAlertEvent;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.notification.service.NotificationMessages;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.storage.AttachmentProcessor;
import com.campusflow.storage.StoredAttachment;
import com.campusflow.user.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Evidence and complaints around a deal.
 * <ul>
 *   <li>Both sides can attach photos/videos while the deal is accepted (packing, hand-over) and during
 *       the complaint window after completion (unboxing), and while a complaint is open.</li>
 *   <li>The buyer can complain within {@value #COMPLAINT_DAYS} days after completion; the seller
 *       answers once; a moderator decides.</li>
 *   <li>Reporters can attach evidence to their own open reports.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class DisputeService {

    static final int COMPLAINT_DAYS = 3;
    static final Duration COMPLAINT_WINDOW = Duration.ofDays(COMPLAINT_DAYS);
    static final int MAX_DEAL_EVIDENCE_PER_USER = 5;
    static final int MAX_REPORT_EVIDENCE = 3;
    static final int MAX_DEAL_CHAT_MESSAGES = 500;
    private static final String FOLDER = "evidence";

    private final JdbcTemplate db;
    private final DisputeRepository disputeRepository;
    private final com.campusflow.payment.service.EscrowService escrow;
    private final EvidenceFileRepository evidenceRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final ReportRepository reportRepository;
    private final UserRepository userRepository;
    private final AttachmentProcessor attachmentProcessor;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;

    // Token roles can outlive a role change. Check the current staff assignment as well.
    public void requireStaff(long actor) {
        if (db.queryForList("""
                SELECT u.id FROM users u JOIN user_roles ur ON u.id=ur.user_id JOIN roles r ON r.id=ur.role_id
                WHERE u.id=? AND u.is_active=1 AND r.name IN ('ROLE_ADMIN','ROLE_MODERATOR')
                """,Long.class,actor).isEmpty())
            throw ApiException.forbidden("Tài khoản không còn quyền xử lý hồ sơ.");
    }

    // ------------------------------------------------------------------ deal evidence

    @Transactional
    public EvidenceResponse addDealEvidence(Long userId, Long exchangeRequestId, MultipartFile file, String caption) {
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        Optional<Dispute> dispute = disputeRepository.findByExchangeRequestId(exchangeRequestId);
        boolean returning = exchange.getItem().getItemType() == ItemType.SALE
                && escrow.returning(exchangeRequestId);
        boolean open = returning || exchange.getStatus() == ExchangeStatus.ACCEPTED
                || (exchange.getStatus() == ExchangeStatus.COMPLETED && withinComplaintWindow(exchange))
                || dispute.map(Dispute::isOpen).orElse(false);
        if (!open) {
            throw ApiException.conflict("Evidence can be added while the deal is active or during the complaint window");
        }
        int limit = MAX_DEAL_EVIDENCE_PER_USER + (returning ? 3 : 0);
        if (evidenceRepository.countByExchangeRequestIdAndUploadedById(exchangeRequestId, userId) >= limit) {
            throw ApiException.conflict("You can attach at most " + limit + " files to a deal");
        }
        EvidenceFile saved = save(file, caption, userId, exchange, null);
        return EvidenceResponse.from(saved, exchange, dispute.map(Dispute::getCreatedAt).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<EvidenceResponse> dealEvidence(Long userId, Long exchangeRequestId) {
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        return evidenceOf(exchange, disputeRepository.findByExchangeRequestId(exchangeRequestId).map(Dispute::getCreatedAt).orElse(null));
    }

    // ------------------------------------------------------------------ report evidence

    @Transactional
    public EvidenceResponse addReportEvidence(Long userId, Long reportId, MultipartFile file, String caption) {
        Report report = reportRepository.findById(reportId)
                .filter(found -> found.getReporter() != null && found.getReporter().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Report not found"));
        if (!report.isOpen()) {
            throw ApiException.conflict("This report has already been handled");
        }
        if (evidenceRepository.countByReportId(reportId) >= MAX_REPORT_EVIDENCE) {
            throw ApiException.conflict("A report can have at most " + MAX_REPORT_EVIDENCE + " files");
        }
        return EvidenceResponse.from(save(file, caption, userId, null, report), null, null);
    }

    @Transactional(readOnly = true)
    public List<EvidenceResponse> reportEvidence(Long reportId) {
        return evidenceRepository.findByReportIdOrderByIdAsc(reportId).stream()
                .map(file -> EvidenceResponse.from(file, null, null)).toList();
    }

    // ------------------------------------------------------------------ complaints

    @Transactional
    public DisputeResponse open(Long userId, Long exchangeRequestId, OpenDisputeRequest request) {
        escrow.lockExchange(exchangeRequestId);
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        if (!exchange.isRequester(userId)) {
            throw ApiException.forbidden("Only the buyer or receiver can open a complaint");
        }
        if (exchange.getStatus() != ExchangeStatus.COMPLETED) {
            throw ApiException.conflict("You can complain about a deal once it is completed");
        }
        if (!withinComplaintWindow(exchange)) {
            throw ApiException.conflict("Complaints must be opened within " + COMPLAINT_DAYS + " days after the hand-over");
        }
        if (disputeRepository.findByExchangeRequestId(exchangeRequestId).isPresent()) {
            throw ApiException.conflict("A complaint about this deal already exists");
        }
        escrow.guardReview(exchangeRequestId);
        escrow.freeze(exchangeRequestId,userId);
        Dispute dispute = disputeRepository.save(Dispute.builder()
                .exchangeRequest(exchange).reason(request.reason()).description(request.description().strip()).build());
        notificationService.create(NotificationMessages.forDisputeOpened(dispute));
        events.publishEvent(new StaffAlertEvent("DISPUTE", dispute.getId(), exchange.getItem().getTitle()));
        return toResponse(dispute);
    }

    @Transactional(readOnly = true)
    public Optional<DisputeResponse> forDeal(Long userId, Long exchangeRequestId) {
        loadAsParticipant(userId, exchangeRequestId);
        return disputeRepository.findByExchangeRequestId(exchangeRequestId).map(this::toResponse);
    }

    /** The seller (giver) tells their side once; evidence goes through {@link #addDealEvidence}. */
    @Transactional
    public DisputeResponse respond(Long userId, Long exchangeRequestId, String response) {
        escrow.lockExchange(exchangeRequestId);
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        if (!exchange.isOwner(userId)) {
            throw ApiException.forbidden("Only the seller can answer a complaint");
        }
        Dispute dispute = disputeRepository.findByExchangeRequestId(exchangeRequestId)
                .orElseThrow(() -> ApiException.notFound("Complaint not found"));
        if (!dispute.isOpen()) {
            throw ApiException.conflict("This complaint has already been decided");
        }
        if (dispute.getSellerResponse() != null) {
            throw ApiException.conflict("You have already answered this complaint");
        }
        dispute.setSellerResponse(response.strip());
        dispute.setSellerRespondedAt(Instant.now());
        notificationService.create(NotificationMessages.forDisputeResponded(dispute));
        return toResponse(dispute);
    }

    // ------------------------------------------------------------------ moderators

    @Transactional(readOnly = true)
    public PageResponse<DisputeResponse> queue(DisputeStatus status, Integer page, Integer size) {
        return PageResponse.of(disputeRepository.findQueue(status, PageQuery.of(page, size, Sort.unsorted())),
                dispute -> DisputeResponse.from(dispute, List.of()));
    }

    @Transactional(readOnly = true)
    public DisputeResponse getForStaff(Long disputeId) {
        return toResponse(load(disputeId));
    }

    /**
     * The buyer-seller chat about the disputed item, for staff deciding the complaint. Students are
     * told this can happen when they open or answer a complaint, and every look is audited, because
     * it is private conversation that staff otherwise never see.
     */
    @Transactional
    public List<DealChatMessage> dealChat(Long staffId, Long disputeId) {
        requireStaff(staffId);
        Dispute dispute = load(disputeId);
        ExchangeRequest deal = dispute.getExchangeRequest();
        Long buyerId = deal.getRequester().getId();
        List<DealChatMessage> messages = conversationRepository.findByItemIdAndBuyerId(deal.getItem().getId(), buyerId)
                .map(conversation -> messageRepository.findByConversationIdOrderByIdAsc(conversation.getId(),
                                PageRequest.of(0, MAX_DEAL_CHAT_MESSAGES)).stream()
                        .map(message -> new DealChatMessage(message.getId(),
                                message.getSender().getId().equals(buyerId) ? "BUYER" : "SELLER",
                                message.getSender().getFullName(), message.getContent(), message.getAttachmentUrl(),
                                message.getAttachmentType(), message.getCreatedAt()))
                        .toList())
                .orElse(List.of());
        auditService.record(staffId, AuditAction.DEAL_CHAT_VIEWED, "DISPUTE", disputeId,
                "read " + messages.size() + " message(s) of the buyer-seller chat");
        return messages;
    }

    @Transactional
    public DisputeResponse resolve(Long staffId, Long disputeId, boolean buyerWins, String note) {
        requireStaff(staffId);
        Dispute dispute = load(disputeId);
        if (escrow.frozen(dispute.getExchangeRequest().getId()) || escrow.hasCase(dispute.getExchangeRequest().getId()))
            throw ApiException.conflict("Hãy xử lý khoản đang giữ trong hồ sơ trung gian.");
        return recordDecision(staffId,dispute,buyerWins,note);
    }

    DisputeResponse recordDecision(Long staffId, Dispute dispute, boolean buyerWins, String note) {
        Long disputeId=dispute.getId();
        if (!dispute.isOpen()) {
            throw ApiException.conflict("This complaint has already been decided");
        }
        ExchangeRequest deal = dispute.getExchangeRequest();
        if (deal.getRequester().getId().equals(staffId) || deal.getOwner().getId().equals(staffId)) {
            // Nobody judges their own case: another staff member has to decide it
            throw ApiException.forbidden("You cannot decide a complaint about your own deal");
        }
        dispute.setStatus(buyerWins ? DisputeStatus.RESOLVED_FOR_BUYER : DisputeStatus.RESOLVED_FOR_SELLER);
        dispute.setResolutionNote(note == null || note.isBlank() ? null : note.strip());
        dispute.setResolvedBy(userRepository.getReferenceById(staffId));
        dispute.setResolvedAt(Instant.now());
        ExchangeRequest exchange = dispute.getExchangeRequest();
        notificationService.create(NotificationMessages.forDisputeResolved(dispute, exchange.getRequester()));
        notificationService.create(NotificationMessages.forDisputeResolved(dispute, exchange.getOwner()));
        auditService.record(staffId, AuditAction.DISPUTE_RESOLVED, "DISPUTE", disputeId,
                (buyerWins ? "buyer" : "seller") + (dispute.getResolutionNote() == null ? "" : ": " + dispute.getResolutionNote()));
        events.publishEvent(new DisputeResolvedEvent(dispute, buyerWins));
        return toResponse(dispute);
    }

    // ------------------------------------------------------------------ helpers

    static boolean withinComplaintWindow(ExchangeRequest exchange) {
        return exchange.getCompletedAt() != null && Instant.now().isBefore(exchange.getCompletedAt().plus(COMPLAINT_WINDOW));
    }

    private EvidenceFile save(MultipartFile file, String caption, Long userId, ExchangeRequest exchange, Report report) {
        if (caption != null && caption.strip().length() > 300) {
            throw ApiException.badRequest("Caption can be at most 300 characters");
        }
        StoredAttachment stored = attachmentProcessor.store(FOLDER, file);
        return evidenceRepository.save(EvidenceFile.builder()
                .exchangeRequest(exchange)
                .report(report)
                .uploadedBy(userRepository.getReferenceById(userId))
                .url(stored.url())
                .type(stored.type())
                .sha256(stored.sha256())
                .sizeBytes(stored.sizeBytes())
                .caption(caption == null || caption.isBlank() ? null : caption.strip())
                .build());
    }

    List<EvidenceResponse> evidenceOf(ExchangeRequest exchange, Instant disputeOpenedAt) {
        return evidenceRepository.findByExchangeRequestIdOrderByIdAsc(exchange.getId()).stream()
                .map(file -> EvidenceResponse.from(file, exchange, disputeOpenedAt)).toList();
    }

    private DisputeResponse toResponse(Dispute dispute) {
        return DisputeResponse.from(dispute, evidenceOf(dispute.getExchangeRequest(), dispute.getCreatedAt()));
    }

    private Dispute load(Long disputeId) {
        return disputeRepository.findWithDetailsById(disputeId).orElseThrow(() -> ApiException.notFound("Complaint not found"));
    }

    private ExchangeRequest loadAsParticipant(Long userId, Long exchangeRequestId) {
        return exchangeRepository.findWithDetailsById(exchangeRequestId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
    }
}
