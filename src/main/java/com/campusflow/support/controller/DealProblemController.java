package com.campusflow.support.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.support.dto.CaseDecisionRequest;
import com.campusflow.support.dto.CaseDecisionResponse;
import com.campusflow.support.dto.DealProblemRequest;
import com.campusflow.support.dto.StaffDealResponse;
import com.campusflow.support.dto.TicketResponse;
import com.campusflow.support.service.CaseService;
import com.campusflow.support.service.SupportService;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Problems with a deal go straight to the moderation team as a support conversation linked to the
 * deal; staff see the deal with its payments and can end it for either side.
 */
@Tag(name = "Deal problems", description = "Report a problem about a deal; staff review and decide it")
@RestController
@RequiredArgsConstructor
public class DealProblemController {

    private final SupportService supportService;
    private final CaseService caseService;

    @Operation(summary = "Report a problem about your deal to the team (no-show, wrong item, refund...); add photos to the returned ticket")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping("/api/exchange-requests/{id}/problems")
    @ResponseStatus(HttpStatus.CREATED)
    public TicketResponse report(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody DealProblemRequest request) {
        return supportService.reportDealProblem(userId, id, request.reason(), request.message());
    }

    @Operation(summary = "Your problem reports about this deal, newest first")
    @GetMapping("/api/exchange-requests/{id}/problems")
    public List<TicketResponse> mine(@CurrentUserId Long userId, @PathVariable Long id) {
        return supportService.myTicketsForExchange(userId, id);
    }

    @Operation(summary = "Staff: a deal with its payments and problem reports")
    @GetMapping("/api/moderation/exchanges/{id}")
    public StaffDealResponse dealForStaff(@PathVariable Long id) {
        return supportService.dealForStaff(id);
    }

    @Operation(summary = "Staff: settle a reported deal in one step: money (refund, payout or split), sanctions, listing")
    @PostMapping("/api/moderation/exchanges/{id}/decision")
    public CaseDecisionResponse decide(@CurrentUserId Long staffId, @PathVariable Long id,
            @Valid @RequestBody CaseDecisionRequest request) {
        return caseService.decide(staffId, id, request);
    }
}
