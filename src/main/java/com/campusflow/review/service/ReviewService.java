package com.campusflow.review.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.entity.ReportReason;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.moderation.entity.ReportTargetType;
import com.campusflow.moderation.event.StaffAlertEvent;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.moderation.service.AutoModerationService;
import com.campusflow.moderation.service.ContentFilter;
import com.campusflow.moderation.service.ContentFilter.Screening;
import com.campusflow.review.dto.ReviewMediationRequest;
import com.campusflow.review.dto.ReviewMessageResponse;
import com.campusflow.review.dto.ReviewRequest;
import com.campusflow.review.dto.ReviewResponse;
import com.campusflow.review.dto.StaffReviewResponse;
import com.campusflow.review.entity.Review;
import com.campusflow.review.entity.ReviewDealKind;
import com.campusflow.review.entity.ReviewEdit;
import com.campusflow.review.entity.ReviewMessage;
import com.campusflow.review.event.ReviewCreatedEvent;
import com.campusflow.review.event.ReviewMessageEvent;
import com.campusflow.review.event.ReviewRepliedEvent;
import com.campusflow.review.event.ReviewUpdatedEvent;
import com.campusflow.review.repository.ReviewEditRepository;
import com.campusflow.review.repository.ReviewMessageRepository;
import com.campusflow.review.repository.ReviewRepository;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviews that are fair to both sides. A review is public at once, but a low rating needs a reason,
 * deals paid through CampusFlow count more than in-person ones (they are much harder to fake), the
 * two sides can talk the problem over and the writer can update the review afterwards, and either
 * side can ask the moderation team to mediate (including when someone demands money to change it).
 */
@Service
@RequiredArgsConstructor
public class ReviewService {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");
    /** A low rating this soon after receiving a low rating from the same person looks like retaliation. */
    static final Duration RETALIATION_WINDOW = Duration.ofHours(48);
    static final int MAX_THREAD_MESSAGES = 200;
    /** Bayesian prior: every score starts as if it had this much weight of {@link #PRIOR_RATING} reviews. */
    static final double PRIOR_WEIGHT = 2.0;
    static final double PRIOR_RATING = 4.0;

    private final ReviewRepository reviewRepository;
    private final ReviewEditRepository editRepository;
    private final ReviewMessageRepository messageRepository;
    private final ExchangeRequestRepository exchangeRequestRepository;
    private final UserRepository userRepository;
    private final ReportRepository reportRepository;
    private final DisputeRepository disputeRepository;
    private final SupportTicketRepository ticketRepository;
    private final ApplicationEventPublisher events;
    private final ContentFilter contentFilter;
    private final AutoModerationService autoModeration;
    private final AuditService auditService;

    /** Each participant of a COMPLETED exchange can review the other participant once. */
    @Transactional
    public ReviewResponse create(Long userId, Long exchangeRequestId, ReviewRequest request) {
        ExchangeRequest exchange = exchangeRequestRepository.findWithDetailsById(exchangeRequestId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
        if (exchange.getStatus() != ExchangeStatus.COMPLETED) {
            throw ApiException.conflict("You can only review a completed exchange");
        }
        if (reviewRepository.existsByExchangeRequestIdAndReviewerId(exchangeRequestId, userId)) {
            throw ApiException.conflict("You have already reviewed this exchange");
        }
        requireExplainedLowRating(request);

        Screening screening = contentFilter.screen(request.comment());
        User reviewer = userRepository.getReferenceById(userId);
        User reviewee = exchange.counterpartOf(userId);
        Review review = Review.builder()
                .exchangeRequest(exchange)
                .reviewer(reviewer)
                .reviewee(reviewee)
                .rating(request.rating())
                .comment(blankToNull(request.comment()))
                .lowRatingReason(request.rating() <= 2 ? request.lowRatingReason() : null)
                .dealKind(dealKindOf(exchange))
                .build();
        review.setSuspectedRetaliation(looksLikeRetaliation(review));
        review.setContradictsDeal(contradictsTheDeal(review, exchange));
        reviewRepository.save(review);
        reviewRepository.flush();
        autoModeration.flagReview(review, screening);
        recalculateReputation(reviewee);
        events.publishEvent(new ReviewCreatedEvent(review));
        return ReviewResponse.from(review);
    }

    /**
     * The writer changes their review, e.g. after the other side made up for a problem. Allowed for
     * {@link Review#EDIT_WINDOW}, at most {@link Review#MAX_EDITS} times; the rating can only go down
     * within {@link Review#LOWER_WINDOW} of posting and never after the writer marked it resolved, so a
     * review cannot be used as leverage ("pay or I lower it"). Every version is kept for moderators.
     */
    @Transactional
    public ReviewResponse update(Long userId, Long reviewId, ReviewRequest request) {
        Review review = loadVisible(reviewId);
        if (!review.isWrittenBy(userId)) {
            throw ApiException.forbidden("Only the writer can change a review");
        }
        Instant now = Instant.now();
        if (now.isAfter(review.editableUntil())) {
            throw ApiException.conflict("Reviews can only be changed within 30 days");
        }
        if (review.getEditCount() >= Review.MAX_EDITS) {
            throw ApiException.conflict("A review can only be changed twice");
        }
        boolean lowered = request.rating() < review.getRating();
        if (lowered && (review.getResolvedAt() != null || now.isAfter(review.getCreatedAt().plus(Review.LOWER_WINDOW)))) {
            throw ApiException.conflict("The rating can no longer be lowered, only raised");
        }
        requireExplainedLowRating(request);
        contentFilter.screen(request.comment());

        editRepository.save(ReviewEdit.builder().review(review).oldRating(review.getRating())
                .newRating(request.rating()).oldComment(review.getComment()).build());
        review.setRating(request.rating());
        review.setComment(blankToNull(request.comment()));
        review.setLowRatingReason(request.rating() <= 2 ? request.lowRatingReason() : null);
        review.setEditCount(review.getEditCount() + 1);
        review.setEditedAt(now);
        if (request.rating() > 2) {
            review.setContradictsDeal(false);
        }
        reviewRepository.flush();
        recalculateReputation(review.getReviewee());
        events.publishEvent(new ReviewUpdatedEvent(review, false));
        return ReviewResponse.from(review);
    }

    /** The writer confirms the problem was settled with the other side; from now on the rating can only go up. */
    @Transactional
    public ReviewResponse markResolved(Long userId, Long reviewId) {
        Review review = loadVisible(reviewId);
        if (!review.isWrittenBy(userId)) {
            throw ApiException.forbidden("Only the writer can mark a review as resolved");
        }
        if (review.getResolvedAt() == null) {
            review.setResolvedAt(Instant.now());
            events.publishEvent(new ReviewUpdatedEvent(review, true));
        }
        return ReviewResponse.from(review);
    }

    @Transactional(readOnly = true)
    public PageResponse<ReviewResponse> listForUser(Long userId, Integer page, Integer size) {
        return PageResponse.of(
                reviewRepository.findByRevieweeIdAndHiddenFalse(userId, PageQuery.of(page, size, NEWEST_FIRST)),
                ReviewResponse::from);
    }

    /** Both reviews of a deal, for its two participants (their own hidden review is shown to them as hidden). */
    @Transactional(readOnly = true)
    public List<ReviewResponse> forDeal(Long userId, Long exchangeRequestId) {
        exchangeRequestRepository.findById(exchangeRequestId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
        return reviewRepository.findByExchangeRequestIdOrderByIdAsc(exchangeRequestId).stream()
                .filter(review -> !review.isHidden() || review.isWrittenBy(userId))
                .map(ReviewResponse::from)
                .toList();
    }

    /**
     * The reviewed person answers a review publicly, once. The answer cannot be edited, so it
     * cannot be changed after the reviewer has read it.
     */
    @Transactional
    public ReviewResponse reply(Long userId, Long reviewId, String reply) {
        Review review = loadVisible(reviewId);
        if (!review.isAbout(userId)) {
            throw ApiException.forbidden("Only the reviewed person can reply to a review");
        }
        if (review.getReply() != null) {
            throw ApiException.conflict("You have already replied to this review");
        }
        contentFilter.screen(reply);
        review.setReply(reply.strip());
        review.setRepliedAt(Instant.now());
        events.publishEvent(new ReviewRepliedEvent(review));
        return ReviewResponse.from(review);
    }

    // ------------------------------------------------------------------ talking it over

    @Transactional(readOnly = true)
    public List<ReviewMessageResponse> messages(Long userId, Long reviewId) {
        Review review = loadVisible(reviewId);
        if (!review.involves(userId)) {
            throw ApiException.notFound("Review not found");
        }
        return thread(reviewId);
    }

    /** A private message to the other side about a review (explain, apologise, agree on compensation). */
    @Transactional
    public ReviewMessageResponse sendMessage(Long userId, Long reviewId, String content) {
        Review review = loadVisible(reviewId);
        if (!review.involves(userId)) {
            throw ApiException.notFound("Review not found");
        }
        contentFilter.screen(content);
        ReviewMessage message = messageRepository.save(ReviewMessage.builder().review(review)
                .sender(userRepository.getReferenceById(userId)).content(content.strip()).build());
        messageRepository.flush();
        events.publishEvent(new ReviewMessageEvent(review, userId));
        return ReviewMessageResponse.from(messageRepository.findById(message.getId()).orElse(message));
    }

    /**
     * One side asks the moderation team to step in. It becomes a report about the review, so it
     * appears in the moderators' queue; the review is labelled "being reviewed" until they decide.
     * Saying the review is false, or that money is demanded for changing it, is for the reviewed person.
     */
    @Transactional
    public ReviewResponse requestMediation(Long userId, Long reviewId, ReviewMediationRequest request) {
        Review review = loadVisible(reviewId);
        if (!review.involves(userId)) {
            throw ApiException.notFound("Review not found");
        }
        boolean subject = review.isAbout(userId);
        if (!subject && (request.reason() == ReviewMediationRequest.Reason.FALSE_REVIEW
                || request.reason() == ReviewMediationRequest.Reason.EXTORTION)) {
            throw ApiException.badRequest("Only the reviewed person can report the review as false or as extortion");
        }
        User other = subject ? review.getReviewer() : review.getReviewee();
        if (reportRepository.existsOpenDuplicate(userId, ReportTargetType.REVIEW, null, reviewId, null, other.getId())) {
            throw ApiException.conflict("You already asked the moderation team about this review");
        }
        ReportReason reason = switch (request.reason()) {
            case FALSE_REVIEW -> ReportReason.FALSE_REVIEW;
            case EXTORTION -> ReportReason.REVIEW_EXTORTION;
            case HARASSMENT -> ReportReason.HARASSMENT;
            case OTHER -> ReportReason.OTHER;
        };
        Report report = reportRepository.save(Report.builder()
                .reporter(userRepository.getReferenceById(userId))
                .targetType(ReportTargetType.REVIEW)
                .targetReview(review)
                .targetUser(other)
                .reason(reason)
                .details(request.message().strip())
                .build());
        review.setUnderReview(true);
        events.publishEvent(new StaffAlertEvent("REPORT", report.getId(), "Review mediation: " + reason));
        return ReviewResponse.from(review);
    }

    /** After a moderator handled a report about this review: the label stays only while another report is open. */
    @Transactional
    public void refreshUnderReview(Review review) {
        review.setUnderReview(reportRepository.existsByTargetReview_IdAndStatus(review.getId(), ReportStatus.OPEN));
    }

    // ------------------------------------------------------------------ moderators

    /** The review with its flags, earlier versions and the writer's reviewing habits. */
    @Transactional(readOnly = true)
    public StaffReviewResponse forStaff(Long reviewId) {
        Review review = reviewRepository.findWithDetailsById(reviewId).orElseThrow(() -> ApiException.notFound("Review not found"));
        Long writerId = review.getReviewer().getId();
        return new StaffReviewResponse(ReviewResponse.from(review), review.isSuspectedRetaliation(), review.isContradictsDeal(),
                review.isWeightReduced(), review.weight(),
                editRepository.findByReviewIdOrderByIdAsc(reviewId).stream().map(StaffReviewResponse.Edit::from).toList(),
                reviewRepository.countByReviewerId(writerId), reviewRepository.countByReviewerIdAndRatingLessThanEqual(writerId, 2),
                messageRepository.findByReviewIdOrderByIdAsc(reviewId, PageRequest.of(0, MAX_THREAD_MESSAGES)).size());
    }

    /**
     * The two sides' private messages about a review. Only once one of them asked the moderation team
     * (they are told staff will read it); every read is audited.
     */
    @Transactional
    public List<ReviewMessageResponse> messagesForStaff(Long staffId, Long reviewId) {
        Review review = reviewRepository.findWithDetailsById(reviewId).orElseThrow(() -> ApiException.notFound("Review not found"));
        if (!reportRepository.existsByTargetReview_Id(reviewId)) {
            throw ApiException.forbidden("Nobody asked the moderation team about this review");
        }
        if (review.involves(staffId)) {
            throw ApiException.forbidden("You are part of this review; another staff member must handle it");
        }
        List<ReviewMessageResponse> messages = thread(reviewId);
        auditService.record(staffId, AuditAction.REVIEW_THREAD_VIEWED, "REVIEW", reviewId,
                "read " + messages.size() + " message(s) between the two sides");
        return messages;
    }

    /** Keeps a review visible but makes it count a quarter as much (or undoes that). */
    @Transactional
    public void setWeightReduced(Long staffId, Long reviewId, boolean reduced, String note) {
        Review review = reviewRepository.findWithDetailsById(reviewId).orElseThrow(() -> ApiException.notFound("Review not found"));
        if (review.involves(staffId)) {
            throw ApiException.forbidden("You are part of this review; another staff member must handle it");
        }
        if (review.isWeightReduced() == reduced) {
            return;
        }
        review.setWeightReduced(reduced);
        reviewRepository.flush();
        recalculateReputation(review.getReviewee());
        auditService.record(staffId, reduced ? AuditAction.REVIEW_WEIGHT_REDUCED : AuditAction.REVIEW_WEIGHT_RESTORED,
                "REVIEW", reviewId, note);
    }

    // ------------------------------------------------------------------ reputation

    /**
     * Recomputes from all visible reviews instead of adjusting incrementally, so the score can never drift.
     * Each review counts by how its deal was verified ({@link Review#weight()}), and the average starts from
     * a prior of {@link #PRIOR_RATING} worth {@link #PRIOR_WEIGHT}, so one review cannot make or break a
     * new account.
     */
    @Transactional
    public void recalculateReputation(User user) {
        List<Review> reviews = reviewRepository.findAllByRevieweeIdAndHiddenFalse(user.getId());
        user.setReviewCount(reviews.size());
        user.setReputationScore(reviews.isEmpty() ? null : BigDecimal.valueOf(weightedScore(reviews)).setScale(2, RoundingMode.HALF_UP));
    }

    static double weightedScore(List<Review> reviews) {
        double weight = PRIOR_WEIGHT;
        double total = PRIOR_WEIGHT * PRIOR_RATING;
        for (Review review : reviews) {
            weight += review.weight();
            total += review.weight() * review.getRating();
        }
        return total / weight;
    }

    // ------------------------------------------------------------------ helpers

    private Review loadVisible(Long reviewId) {
        return reviewRepository.findWithDetailsById(reviewId)
                .filter(found -> !found.isHidden())
                .orElseThrow(() -> ApiException.notFound("Review not found"));
    }

    private List<ReviewMessageResponse> thread(Long reviewId) {
        return messageRepository.findByReviewIdOrderByIdAsc(reviewId, PageRequest.of(0, MAX_THREAD_MESSAGES)).stream()
                .map(ReviewMessageResponse::from).toList();
    }

    private static void requireExplainedLowRating(ReviewRequest request) {
        if (request.rating() > 2) {
            return;
        }
        if (request.lowRatingReason() == null) {
            throw ApiException.badRequest("Choose what went wrong for a 1-2 star review");
        }
        String comment = request.comment() == null ? "" : request.comment().strip();
        if (comment.length() < ReviewRequest.MIN_LOW_RATING_COMMENT) {
            throw ApiException.badRequest("Explain a 1-2 star review in at least 20 characters");
        }
    }

    static ReviewDealKind dealKindOf(ExchangeRequest exchange) {
        if (!exchange.isReceiverConfirmed()) {
            return ReviewDealKind.UNCONFIRMED;
        }
        return exchange.getPaidAt() != null ? ReviewDealKind.VIA_CAMPUSFLOW : ReviewDealKind.IN_PERSON;
    }

    /** A low rating within 48 hours of receiving a low rating from the same person for the same deal. */
    private boolean looksLikeRetaliation(Review review) {
        if (review.getRating() > 2) {
            return false;
        }
        Instant since = Instant.now().minus(RETALIATION_WINDOW);
        return reviewRepository.findByExchangeRequestIdAndReviewerId(review.getExchangeRequest().getId(), review.getReviewee().getId())
                .filter(received -> received.getRating() <= 2 && received.getCreatedAt() != null && received.getCreatedAt().isAfter(since))
                .isPresent();
    }

    /**
     * The receiver complains about the item itself, yet confirmed receipt and never reported a problem
     * or opened a complaint. Not proof of anything, just a flag for moderators.
     */
    private boolean contradictsTheDeal(Review review, ExchangeRequest exchange) {
        if (review.getLowRatingReason() == null || !review.getLowRatingReason().aboutTheItem()) {
            return false;
        }
        Long writerId = review.getReviewer().getId();
        if (!exchange.isRequester(writerId) || !exchange.isReceiverConfirmed()) {
            return false;
        }
        boolean raised = disputeRepository.findByExchangeRequestId(exchange.getId()).isPresent()
                || ticketRepository.findByRelatedExchangeIdOrderByIdAsc(exchange.getId()).stream()
                        .anyMatch(ticket -> ticket.getUser().getId().equals(writerId));
        return !raised;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
