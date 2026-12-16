package com.campusflow.trust.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.trust.dto.StaffNoteRequest;
import com.campusflow.trust.dto.StaffNoteResponse;
import com.campusflow.trust.dto.StrikeResponse;
import com.campusflow.trust.dto.TrustSummary;
import com.campusflow.trust.service.StaffNoteService;
import com.campusflow.trust.service.TrustService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Trust", description = "Reliability of trading partners, strikes and temporary trading blocks")
@RestController
@RequiredArgsConstructor
public class TrustController {

    private final TrustService trustService;
    private final StaffNoteService staffNoteService;

    @Operation(summary = "The other side's record in this deal (completed deals, recent strikes, account age)")
    @GetMapping("/api/exchange-requests/{id}/counterpart-trust")
    public TrustSummary counterpart(@CurrentUserId Long userId, @PathVariable Long id) {
        return trustService.counterpartSummary(userId, id);
    }

    @Operation(summary = "Your own record and whether you can trade")
    @GetMapping("/api/users/me/trust")
    public TrustSummary mine(@CurrentUserId Long userId) {
        return trustService.summary(userId);
    }

    @Operation(summary = "Staff: a user's record and strikes")
    @GetMapping("/api/moderation/users/{id}/trust")
    public TrustSummary forStaff(@PathVariable Long id) {
        return trustService.summary(id);
    }

    @Operation(summary = "Staff: a user's strikes and warnings, newest first")
    @GetMapping("/api/moderation/users/{id}/strikes")
    public List<StrikeResponse> strikes(@PathVariable Long id) {
        return trustService.strikesOf(id);
    }

    @Operation(summary = "Staff: internal notes about a user, newest first (the user never sees them)")
    @GetMapping("/api/moderation/users/{id}/notes")
    public List<StaffNoteResponse> notes(@PathVariable Long id) {
        return staffNoteService.notesAbout(id);
    }

    @Operation(summary = "Staff: add an internal note about a user (e.g. why they were reminded)")
    @PostMapping("/api/moderation/users/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public StaffNoteResponse addNote(@CurrentUserId Long staffId, @PathVariable Long id,
            @Valid @RequestBody StaffNoteRequest request) {
        return staffNoteService.add(staffId, id, request.content());
    }

    @Operation(summary = "Staff: take back a strike recorded by mistake")
    @PostMapping("/api/moderation/strikes/{id}/pardon")
    public StrikeResponse pardon(@CurrentUserId Long staffId, @PathVariable Long id) {
        return trustService.pardon(staffId, id);
    }
}
