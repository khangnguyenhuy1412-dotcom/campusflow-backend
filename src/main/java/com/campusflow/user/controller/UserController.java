package com.campusflow.user.controller;

import com.campusflow.auth.dto.ChangePasswordRequest;
import com.campusflow.auth.service.PasswordService;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.service.ItemService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.review.dto.ReviewResponse;
import com.campusflow.review.service.ReviewService;
import com.campusflow.user.dto.NotificationSettingsRequest;
import com.campusflow.user.dto.BioRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import com.campusflow.user.dto.PublicProfileResponse;
import com.campusflow.user.dto.UpdateProfileRequest;
import com.campusflow.user.dto.UserResponse;
import com.campusflow.user.dto.UserStatsResponse;
import com.campusflow.user.dto.BadgeResponse;
import com.campusflow.user.dto.BadgePinsRequest;
import com.campusflow.user.service.BadgeService;
import com.campusflow.user.service.UserService;
import com.campusflow.user.service.UserStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * /api/users/me/** is the logged-in user's own account (login required).
 * /api/users/{id}/** is the public profile of any user (no login, no email or phone).
 */
@Tag(name = "Users", description = "Your account (/me) and public profiles")
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final PasswordService passwordService;
    private final ItemService itemService;
    private final ReviewService reviewService;
    private final UserStatsService userStatsService;
    private final BadgeService badgeService;

    @Operation(summary = "Your account")
    @GetMapping("/me")
    public UserResponse me(@CurrentUserId Long userId) {
        return userService.getById(userId);
    }

    @Operation(summary = "Update your profile")
    @PutMapping("/me")
    public UserResponse updateProfile(@CurrentUserId Long userId, @Valid @RequestBody UpdateProfileRequest request) {
        return userService.updateProfile(userId, request);
    }

    @Operation(summary = "Upload your avatar (JPEG/PNG)")
    @RateLimit(policy = RateLimitPolicy.UPLOAD, key = RateLimit.Key.USER)
    @PostMapping(path = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserResponse updateAvatar(@CurrentUserId Long userId, @RequestParam("file") MultipartFile file) {
        return userService.updateAvatar(userId, file);
    }

    @PutMapping("/me/bio")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateBio(@CurrentUserId Long userId, @Valid @RequestBody BioRequest request) {
        userService.updateBio(userId, request.bio());
    }

    @RateLimit(policy = RateLimitPolicy.UPLOAD, key = RateLimit.Key.USER)
    @PostMapping(path = "/me/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateCover(@CurrentUserId Long userId, @RequestParam("file") MultipartFile file) {
        userService.updateCover(userId, file);
    }

    @DeleteMapping("/me/cover")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetCover(@CurrentUserId Long userId) {
        userService.updateCover(userId, null);
    }

    @Operation(summary = "Change your password; logs out other sessions")
    @RateLimit(policy = RateLimitPolicy.PASSWORD_CHANGE, key = RateLimit.Key.USER)
    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@CurrentUserId Long userId, @Valid @RequestBody ChangePasswordRequest request) {
        passwordService.changePassword(userId, request);
    }

    @Operation(summary = "Turn notification emails on or off")
    @PutMapping("/me/notification-settings")
    public UserResponse updateNotificationSettings(@CurrentUserId Long userId,
            @Valid @RequestBody NotificationSettingsRequest request) {
        return userService.updateNotificationSettings(userId, request);
    }

    @Operation(summary = "Your numbers: listings per status, views, saves, completed exchanges, reputation")
    @GetMapping("/me/stats")
    public UserStatsResponse myStats(@CurrentUserId Long userId) {
        return userStatsService.forUser(userId);
    }

    @Operation(summary = "Your listings, any status")
    @GetMapping("/me/items")
    public PageResponse<ItemSummaryResponse> myItems(@CurrentUserId Long userId,
            @RequestParam(required = false) ItemStatus status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return itemService.listMine(userId, status, page, size);
    }

    @Operation(summary = "Your badges with private progress for each condition")
    @GetMapping("/me/badges")
    public List<BadgeResponse> myBadges(@CurrentUserId Long userId) {
        return badgeService.myBadges(userId);
    }

    @Operation(summary = "Choose up to three earned badges in display order")
    @PutMapping("/me/badges/pins")
    public List<BadgeResponse> pinBadges(@CurrentUserId Long userId, @Valid @RequestBody BadgePinsRequest request) {
        return badgeService.pinBadges(userId, request.codes());
    }

    @Operation(summary = "Public collection of earned badges")
    @GetMapping("/{id}/badges")
    public List<BadgeResponse> badges(@PathVariable Long id) {
        return badgeService.badgesOf(id);
    }

    @Operation(summary = "Public profile (no email or phone)")
    @GetMapping("/{id}")
    public PublicProfileResponse profile(@PathVariable Long id) {
        return userService.getPublicProfile(id);
    }

    @Operation(summary = "A user's public listings")
    @GetMapping("/{id}/items")
    public PageResponse<ItemSummaryResponse> items(@PathVariable Long id,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return itemService.listPublicByOwner(id, page, size);
    }

    @Operation(summary = "Reviews a user received")
    @GetMapping("/{id}/reviews")
    public PageResponse<ReviewResponse> reviews(@PathVariable Long id,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return reviewService.listForUser(id, page, size);
    }
}
