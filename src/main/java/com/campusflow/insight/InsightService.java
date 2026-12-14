package com.campusflow.insight;

import com.campusflow.assistant.service.AssistantTools;
import com.campusflow.assistant.service.StaffAssistantTools;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.moderation.dto.ReportDetailResponse;
import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.moderation.service.ModerationService;
import com.campusflow.review.dto.ReviewMessageResponse;
import com.campusflow.review.dto.ReviewRequest;
import com.campusflow.review.dto.StaffReviewResponse;
import com.campusflow.review.entity.Review;
import com.campusflow.review.repository.ReviewRepository;
import com.campusflow.review.service.ReviewService;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.user.dto.PublicProfileResponse;
import com.campusflow.user.service.UserService;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The AI notes shown inside pages: for students on listings, profiles and while writing a review; for
 * staff on reports, disputed reviews and user records. Each note comes with the facts it was written
 * from and is cached until those facts change. Notes inform; people decide.
 */
@Service
@RequiredArgsConstructor
public class InsightService {

    static final int MAX_PROFILE_REVIEWS = 40;
    static final int MAX_THREAD_MESSAGES = 60;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final InsightCache cache;
    private final AssistantTools studentFacts;
    private final StaffAssistantTools staffFacts;
    private final UserService userService;
    private final ReviewRepository reviewRepository;
    private final ReviewService reviewService;
    private final ModerationService moderationService;
    private final ReportRepository reportRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final DisputeRepository disputeRepository;
    private final SupportTicketRepository ticketRepository;

    // ------------------------------------------------------------------ students

    /** "AI đánh giá an toàn" on a listing: price comparison, seller trust, the description. */
    public AiInsightResponse listingSafety(Long userId, Long itemId) {
        Map<String, Object> facts = studentFacts.listingSafetyFacts(userId, itemId);
        return cache.note("ITEM_SAFETY", itemId, InsightPrompts.ITEM_SAFETY, facts, 1200);
    }

    /** "AI tóm tắt uy tín" on a profile: themes of the reviews received and the public trading facts. */
    public AiInsightResponse profileSummary(Long profileId) {
        PublicProfileResponse profile = userService.getPublicProfile(profileId);
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("trust", studentFacts.publicTrustFacts(profileId));
        facts.put("reviewsByKind", profile.reviewBreakdown());
        facts.put("reviews", reviewRepository.findAllByRevieweeIdAndHiddenFalse(profileId).stream()
                .sorted(Comparator.comparing(Review::getId).reversed())
                .limit(MAX_PROFILE_REVIEWS)
                .map(InsightService::publicReview)
                .toList());
        return cache.note("PROFILE_SUMMARY", profileId, InsightPrompts.PROFILE_SUMMARY, facts, 1200);
    }

    /** Feedback on a review draft before it is posted; drafts change while typing, so nothing is stored. */
    public AiInsightResponse reviewCoach(ReviewRequest draft) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("rating", draft.rating());
        facts.put("lowRatingReason", draft.lowRatingReason());
        facts.put("draft", draft.comment() == null ? "" : draft.comment().strip());
        return cache.uncached(InsightPrompts.REVIEW_COACH, facts, 1200);
    }

    // ------------------------------------------------------------------ staff

    /** Priority and a suggested next step for a report in the queue. */
    public AiInsightResponse reportTriage(Long reportId) {
        ReportDetailResponse report = moderationService.get(reportId);
        Map<String, Object> facts = new LinkedHashMap<>();
        Map<String, Object> about = new LinkedHashMap<>();
        about.put("id", report.id());
        about.put("targetType", report.targetType());
        about.put("reason", report.reason());
        about.put("details", report.details());
        about.put("automatic", report.automatic());
        about.put("status", report.status());
        about.put("reportedAt", TIME.format(report.createdAt()));
        about.put("listingTitle", report.targetItemTitle());
        about.put("reviewRating", report.targetReviewRating());
        about.put("reviewComment", report.targetReviewComment());
        about.put("commentContent", report.targetCommentContent());
        facts.put("report", about);
        facts.put("otherOpenReportsOnSameTarget", reportRepository.findOpenForSameTarget(report.id(), report.targetItemId(),
                report.targetReviewId(), report.targetCommentId(), report.targetUser().id()).size());
        facts.put("reportedUser", staffFacts.userRecordFacts(report.targetUser().id()));
        return cache.note("REPORT_TRIAGE", reportId, InsightPrompts.REPORT_TRIAGE, facts, 1200);
    }

    /**
     * Analysis of a disputed review including signs of extortion. Reads the private messages between the two
     * sides, which is only allowed once one of them asked the moderators, and is audited like a manual read.
     */
    public AiInsightResponse reviewDispute(Long staffId, Long reviewId) {
        StaffReviewResponse review = reviewService.forStaff(reviewId);
        if (review.review().reviewer().id().equals(staffId) || review.review().reviewee().id().equals(staffId)) {
            throw ApiException.forbidden("You are part of this review; another staff member must handle it");
        }
        List<ReviewMessageResponse> thread = reviewService.messagesForStaff(staffId, reviewId);
        Long writerId = review.review().reviewer().id();

        Map<String, Object> facts = new LinkedHashMap<>();
        Map<String, Object> about = new LinkedHashMap<>();
        about.put("rating", review.review().rating());
        about.put("comment", review.review().comment());
        about.put("lowRatingReason", review.review().lowRatingReason());
        about.put("dealKind", review.review().dealKind());
        about.put("postedAt", TIME.format(review.review().createdAt()));
        about.put("reply", review.review().reply());
        about.put("resolvedByWriter", review.review().resolvedAt() != null);
        about.put("edits", review.edits().stream().map(edit -> Map.of(
                "from", edit.oldRating(), "to", edit.newRating(), "at", TIME.format(edit.editedAt()),
                "oldComment", edit.oldComment() == null ? "" : edit.oldComment())).toList());
        facts.put("review", about);
        facts.put("flags", Map.of(
                "suspectedRetaliation", review.suspectedRetaliation(),
                "itemComplaintWithoutReportedProblem", review.contradictsDeal(),
                "weightReduced", review.weightReduced()));
        facts.put("writerHabits", Map.of("reviewsGiven", review.reviewsGiven(), "lowRatingsGiven", review.lowRatingsGiven()));
        facts.put("deal", dealFacts(review.review().exchangeRequestId()));
        facts.put("requestsToModerators", reportRepository.findByTargetReview_IdOrderByIdAsc(reviewId).stream()
                .map(report -> requestRow(report, writerId)).toList());
        facts.put("privateMessages", thread.stream()
                .skip(Math.max(0, thread.size() - MAX_THREAD_MESSAGES))
                .map(message -> Map.of(
                        "from", message.senderId().equals(writerId) ? "writer" : "reviewed person",
                        "at", TIME.format(message.createdAt()),
                        "text", message.content()))
                .toList());
        return cache.note("REVIEW_DISPUTE", reviewId, InsightPrompts.REVIEW_DISPUTE, facts, 1200);
    }

    /** A quick read of a user's record for staff (no contact or bank details). */
    public AiInsightResponse staffUserSummary(Long userId) {
        Map<String, Object> facts = staffFacts.userRecordFacts(userId);
        return cache.note("STAFF_USER", userId, InsightPrompts.STAFF_USER, facts, 1200);
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> dealFacts(Long exchangeId) {
        ExchangeRequest deal = exchangeRepository.findById(exchangeId).orElseThrow(() -> ApiException.notFound("Deal not found"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", deal.getId());
        data.put("status", deal.getStatus());
        data.put("paidOnline", deal.getPaidAt() != null);
        data.put("receiverConfirmed", deal.isReceiverConfirmed());
        data.put("receiverSaidNotReceived", deal.isReceiverObjected());
        data.put("complaintOpened", disputeRepository.findByExchangeRequestId(exchangeId).isPresent());
        data.put("problemReportsToStaff", ticketRepository.findByRelatedExchangeIdOrderByIdAsc(exchangeId).size());
        return data;
    }

    private static Map<String, Object> requestRow(Report report, Long writerId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("by", report.getReporter() == null ? "system"
                : report.getReporter().getId().equals(writerId) ? "writer" : "reviewed person");
        row.put("reason", report.getReason());
        row.put("message", report.getDetails());
        row.put("status", report.getStatus());
        return row;
    }

    private static Map<String, Object> publicReview(Review review) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("rating", review.getRating());
        row.put("comment", review.getComment());
        row.put("problem", review.getLowRatingReason());
        row.put("dealKind", review.getDealKind());
        row.put("answered", review.getReply() != null);
        row.put("resolved", review.getResolvedAt() != null);
        row.put("date", review.getCreatedAt() == null ? null : DAY.format(review.getCreatedAt()));
        return row;
    }
}
