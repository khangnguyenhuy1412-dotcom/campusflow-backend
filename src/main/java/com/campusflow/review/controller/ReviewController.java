package com.campusflow.review.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.review.dto.ReviewMediationRequest;
import com.campusflow.review.dto.ReviewMessageRequest;
import com.campusflow.review.dto.ReviewMessageResponse;
import com.campusflow.review.dto.ReviewReplyRequest;
import com.campusflow.review.dto.ReviewRequest;
import com.campusflow.review.dto.ReviewResponse;
import com.campusflow.review.dto.ReviewWeightRequest;
import com.campusflow.review.dto.StaffReviewResponse;
import com.campusflow.review.service.ReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Reviews of a user are listed under /api/users/{id}/reviews (UserController). */
@Tag(name = "Reviews", description = "Rate the other party after a completed exchange")
@RestController
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;

    @Operation(summary = "Review the other participant of a completed exchange")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping("/api/exchange-requests/{id}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewResponse create(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReviewRequest request) {
        return reviewService.create(userId, id, request);
    }

    @Operation(summary = "Reply publicly to a review you received (once)")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PutMapping("/api/reviews/{id}/reply")
    public ReviewResponse reply(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReviewReplyRequest request) {
        return reviewService.reply(userId, id, request.reply());
    }

    @Operation(summary = "Both reviews of a deal (participants only)")
    @GetMapping("/api/exchange-requests/{id}/reviews")
    public List<ReviewResponse> forDeal(@CurrentUserId Long userId, @PathVariable Long id) {
        return reviewService.forDeal(userId, id);
    }

    @Operation(summary = "Change your review: within 30 days, twice; lowering only in the first 24 hours and before it is resolved")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PutMapping("/api/reviews/{id}")
    public ReviewResponse update(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReviewRequest request) {
        return reviewService.update(userId, id, request);
    }

    @Operation(summary = "Mark your review as settled with the other side (the rating can then only go up)")
    @PostMapping("/api/reviews/{id}/resolve")
    public ReviewResponse resolve(@CurrentUserId Long userId, @PathVariable Long id) {
        return reviewService.markResolved(userId, id);
    }

    @Operation(summary = "Private messages between the writer and the reviewed person")
    @GetMapping("/api/reviews/{id}/messages")
    public List<ReviewMessageResponse> messages(@CurrentUserId Long userId, @PathVariable Long id) {
        return reviewService.messages(userId, id);
    }

    @Operation(summary = "Write privately to the other side about a review")
    @RateLimit(policy = RateLimitPolicy.CHAT_MESSAGE, key = RateLimit.Key.USER)
    @PostMapping("/api/reviews/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewMessageResponse sendMessage(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReviewMessageRequest request) {
        return reviewService.sendMessage(userId, id, request.content());
    }

    @Operation(summary = "Ask the moderation team to mediate (false review, extortion, harassment)")
    @RateLimit(policy = RateLimitPolicy.REPORT, key = RateLimit.Key.USER)
    @PostMapping("/api/reviews/{id}/mediation")
    public ReviewResponse requestMediation(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReviewMediationRequest request) {
        return reviewService.requestMediation(userId, id, request);
    }

    // /api/moderation/** is limited to moderators and admins in SecurityConfig.

    @Operation(summary = "Review with its flags, earlier versions and the writer's reviewing habits (staff)")
    @GetMapping("/api/moderation/reviews/{id}")
    public StaffReviewResponse forStaff(@PathVariable Long id) {
        return reviewService.forStaff(id);
    }

    @Operation(summary = "Read the two sides' private messages about a reported review (staff, audited)")
    @GetMapping("/api/moderation/reviews/{id}/messages")
    public List<ReviewMessageResponse> messagesForStaff(@CurrentUserId Long staffId, @PathVariable Long id) {
        return reviewService.messagesForStaff(staffId, id);
    }

    @Operation(summary = "Make a review count less in the reputation score, or normal again (staff)")
    @PostMapping("/api/moderation/reviews/{id}/weight")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setWeight(@CurrentUserId Long staffId, @PathVariable Long id,
            @Valid @RequestBody ReviewWeightRequest request) {
        reviewService.setWeightReduced(staffId, id, request.reduced(), request.note());
    }
}
