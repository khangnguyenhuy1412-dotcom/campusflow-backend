package com.campusflow.urgent.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.meetup.dto.MeetupDtos.SpotResponse;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.urgent.dto.UrgentDtos.CreateUrgentRequest;
import com.campusflow.urgent.dto.UrgentDtos.RespondRequest;
import com.campusflow.urgent.dto.UrgentDtos.UrgentView;
import com.campusflow.urgent.service.UrgentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** "Cần gấp ở trường": quick help requests inside one university; live updates on /user/queue/urgent. */
@Tag(name = "Urgent requests", description = "Short-lived 'need it now' requests for students of the same university")
@RestController
@RequestMapping("/api/urgent-requests")
@RequiredArgsConstructor
public class UrgentController {

    private final UrgentService urgentService;

    @Operation(summary = "Open requests of your university, newest first")
    @GetMapping
    public List<UrgentView> board(@CurrentUserId Long userId) {
        return urgentService.board(userId);
    }

    @Operation(summary = "Your requests of the last 24 hours, with the offers you received")
    @GetMapping("/mine")
    public List<UrgentView> mine(@CurrentUserId Long userId) {
        return urgentService.mine(userId);
    }

    @Operation(summary = "Meetup spots of your university")
    @GetMapping("/spots")
    public List<SpotResponse> spots(@CurrentUserId Long userId) {
        return urgentService.spots(userId);
    }

    @Operation(summary = "Post a request (30, 60 or 120 minutes; at most 2 open)")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UrgentView create(@CurrentUserId Long userId, @Valid @RequestBody CreateUrgentRequest request) {
        return urgentService.create(userId, request);
    }

    @Operation(summary = "One request (same university)")
    @GetMapping("/{id}")
    public UrgentView get(@CurrentUserId Long userId, @PathVariable Long id) {
        return urgentService.get(userId, id);
    }

    @Operation(summary = "Offer to help, once per request")
    @RateLimit(policy = RateLimitPolicy.CHAT_MESSAGE, key = RateLimit.Key.USER)
    @PostMapping("/{id}/responses")
    @ResponseStatus(HttpStatus.CREATED)
    public UrgentView respond(@CurrentUserId Long userId, @PathVariable Long id, @Valid @RequestBody RespondRequest request) {
        return urgentService.respond(userId, id, request.message());
    }

    @Operation(summary = "Requester picks a helper; both then see each other's contact details")
    @PostMapping("/{id}/responses/{responseId}/choose")
    public UrgentView choose(@CurrentUserId Long userId, @PathVariable Long id, @PathVariable Long responseId) {
        return urgentService.choose(userId, id, responseId);
    }

    @Operation(summary = "Requester closes the request")
    @PostMapping("/{id}/cancel")
    public UrgentView cancel(@CurrentUserId Long userId, @PathVariable Long id) {
        return urgentService.cancel(userId, id);
    }
}
