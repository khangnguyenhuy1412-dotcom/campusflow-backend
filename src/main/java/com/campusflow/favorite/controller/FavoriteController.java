package com.campusflow.favorite.controller;

import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.favorite.service.FavoriteService;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Saved listings of the logged-in user (login required; a verified email is not needed to save). */
@Tag(name = "Favorites", description = "Save listings to look at again later")
@RestController
@RequestMapping("/api/users/me/favorites")
@RequiredArgsConstructor
public class FavoriteController {

    private final FavoriteService favoriteService;

    @Operation(summary = "Your saved listings, most recently saved first (hidden/removed/deleted ones are left out)")
    @GetMapping
    public PageResponse<ItemSummaryResponse> list(@CurrentUserId Long userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return favoriteService.list(userId, page, size);
    }

    @Operation(summary = "Ids of all your saved listings (to mark them in lists)")
    @GetMapping("/ids")
    public List<Long> ids(@CurrentUserId Long userId) {
        return favoriteService.savedItemIds(userId);
    }

    @Operation(summary = "Save a listing (at most 200; saving twice is fine)")
    @RateLimit(policy = RateLimitPolicy.COMMENT, key = RateLimit.Key.USER)
    @PutMapping("/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void add(@CurrentUserId Long userId, @PathVariable Long itemId) {
        favoriteService.add(userId, itemId);
    }

    @Operation(summary = "Remove a listing from your saved list")
    @DeleteMapping("/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@CurrentUserId Long userId, @PathVariable Long itemId) {
        favoriteService.remove(userId, itemId);
    }
}
