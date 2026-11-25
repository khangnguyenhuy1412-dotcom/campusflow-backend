package com.campusflow.follow.controller;

import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.follow.service.FollowService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.user.dto.UserSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Follow sellers to be notified of their new listings (login required). */
@Tag(name = "Follows", description = "Follow sellers; followers are notified of new listings")
@RestController
@RequiredArgsConstructor
public class FollowController {

    private final FollowService followService;

    @Operation(summary = "Follow a seller (idempotent)")
    @RateLimit(policy = RateLimitPolicy.COMMENT, key = RateLimit.Key.USER)
    @PutMapping("/api/users/{id}/follow")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void follow(@CurrentUserId Long userId, @PathVariable Long id) {
        followService.follow(userId, id);
    }

    @Operation(summary = "Stop following a seller")
    @DeleteMapping("/api/users/{id}/follow")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfollow(@CurrentUserId Long userId, @PathVariable Long id) {
        followService.unfollow(userId, id);
    }

    @Operation(summary = "Sellers you follow, most recent first")
    @GetMapping("/api/users/me/following")
    public PageResponse<UserSummaryResponse> following(@CurrentUserId Long userId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return followService.following(userId, page, size);
    }

    @Operation(summary = "Ids of the sellers you follow (to show the Follow button state)")
    @GetMapping("/api/users/me/following/ids")
    public List<Long> followingIds(@CurrentUserId Long userId) {
        return followService.followingIds(userId);
    }
}
