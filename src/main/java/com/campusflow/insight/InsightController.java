package com.campusflow.insight;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.review.dto.ReviewRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * On-page AI notes. Student ones need a verified student email (/api/ai/** in SecurityConfig); staff ones
 * live under /api/moderation/**. All return the raw facts too, and only facts when AI is off.
 */
@Tag(name = "AI notes", description = "AI notes next to listings, profiles, reviews and moderation cases (inform only)")
@RestController
@RequiredArgsConstructor
public class InsightController {

    private final InsightService insightService;
    private final RiskDigestService riskDigestService;

    @Operation(summary = "AI safety note for a listing: price, seller trust, description")
    @RateLimit(policy = RateLimitPolicy.AI_INSIGHT, key = RateLimit.Key.USER)
    @PostMapping("/api/ai/items/{id}/safety")
    public AiInsightResponse listingSafety(@CurrentUserId Long userId, @PathVariable Long id) {
        return insightService.listingSafety(userId, id);
    }

    @Operation(summary = "AI summary of what reviews say about a user")
    @RateLimit(policy = RateLimitPolicy.AI_INSIGHT, key = RateLimit.Key.USER)
    @PostMapping("/api/ai/users/{id}/summary")
    public AiInsightResponse profileSummary(@PathVariable Long id) {
        return insightService.profileSummary(id);
    }

    @Operation(summary = "AI feedback on a review draft before posting it")
    @RateLimit(policy = RateLimitPolicy.AI_SUGGESTION, key = RateLimit.Key.USER)
    @PostMapping("/api/ai/review-coach")
    public AiInsightResponse reviewCoach(@Valid @RequestBody ReviewRequest draft) {
        return insightService.reviewCoach(draft);
    }

    @Operation(summary = "AI triage of a report: priority and suggested next step (staff)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/ai/reports/{id}/triage")
    public AiInsightResponse reportTriage(@PathVariable Long id) {
        return insightService.reportTriage(id);
    }

    @Operation(summary = "AI analysis of a disputed review incl. signs of extortion; reads the private thread (staff, audited)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/ai/reviews/{id}/analysis")
    public AiInsightResponse reviewDispute(@CurrentUserId Long staffId, @PathVariable Long id) {
        return insightService.reviewDispute(staffId, id);
    }

    @Operation(summary = "AI summary of a user's record (staff)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/ai/users/{id}/summary")
    public AiInsightResponse staffUserSummary(@PathVariable Long id) {
        return insightService.staffUserSummary(id);
    }

    @Operation(summary = "AI overview of the money queue and payment patterns across all data (admins)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/admin/ai/payments/digest")
    public AiInsightResponse paymentDigest() {
        return riskDigestService.paymentDigest();
    }

    @Operation(summary = "AI worklist of open complaints and problem reports (staff)")
    @RateLimit(policy = RateLimitPolicy.AI_STAFF, key = RateLimit.Key.USER)
    @PostMapping("/api/moderation/ai/cases/digest")
    public AiInsightResponse caseDigest() {
        return riskDigestService.caseDigest();
    }
}
