package com.campusflow.meetup.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.meetup.dto.MeetupDtos.MeetupResponse;
import com.campusflow.meetup.dto.MeetupDtos.ProposeMeetupRequest;
import com.campusflow.meetup.dto.MeetupDtos.SpotRequest;
import com.campusflow.meetup.dto.MeetupDtos.SpotResponse;
import com.campusflow.meetup.service.MeetupService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Meeting place and time for an accepted deal, plus the admin list of safe campus spots. */
@Tag(name = "Meetups", description = "Plan where and when to hand an item over; reminders before the meeting")
@RestController
@RequiredArgsConstructor
public class MeetupController {

    private final MeetupService meetupService;

    @Operation(summary = "The meetup of a deal (204 when none was proposed)")
    @GetMapping("/api/exchange-requests/{id}/meetup")
    public ResponseEntity<MeetupResponse> get(@CurrentUserId Long userId, @PathVariable Long id) {
        return meetupService.get(userId, id).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Safe campus spots of both participants' universities")
    @GetMapping("/api/exchange-requests/{id}/meetup-spots")
    public List<SpotResponse> spots(@CurrentUserId Long userId, @PathVariable Long id) {
        return meetupService.spotsFor(userId, id);
    }

    @Operation(summary = "Propose (or change) the place and time; the other side has to confirm")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PutMapping("/api/exchange-requests/{id}/meetup")
    public MeetupResponse propose(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ProposeMeetupRequest request) {
        return meetupService.propose(userId, id, request);
    }

    @Operation(summary = "Confirm the other side's proposal")
    @PostMapping("/api/exchange-requests/{id}/meetup/confirm")
    public MeetupResponse confirm(@CurrentUserId Long userId, @PathVariable Long id) {
        return meetupService.confirm(userId, id);
    }

    @Operation(summary = "Admin: all campus meetup spots")
    @GetMapping("/api/admin/meetup-spots")
    public List<SpotResponse> allSpots() {
        return meetupService.allSpots();
    }

    @Operation(summary = "Admin: add a campus meetup spot")
    @PostMapping("/api/admin/meetup-spots")
    @ResponseStatus(HttpStatus.CREATED)
    public SpotResponse addSpot(@CurrentUserId Long adminId, @Valid @RequestBody SpotRequest request) {
        return meetupService.addSpot(adminId, request);
    }

    @Operation(summary = "Admin: remove a campus meetup spot")
    @DeleteMapping("/api/admin/meetup-spots/{spotId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSpot(@CurrentUserId Long adminId, @PathVariable Long spotId) {
        meetupService.deleteSpot(adminId, spotId);
    }
}
