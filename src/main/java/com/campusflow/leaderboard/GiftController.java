package com.campusflow.leaderboard;

import com.campusflow.common.web.CurrentUserId;
import io.swagger.v3.oas.annotations.Operation;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Gifts in the Campus Points store; /api/admin/** is admin-only in SecurityConfig. */
@RestController
@RequiredArgsConstructor
public class GiftController {

    private final GiftService gifts;

    public record RedeemRequest(Long giftId, Integer price, UUID key, String note) {
    }

    @Operation(summary = "Gifts on offer, your distinct deal partners and your gift requests")
    @GetMapping("/api/users/me/gifts")
    public GiftService.StudentView mine(@CurrentUserId Long userId) {
        return gifts.forStudent(userId);
    }

    @Operation(summary = "Redeem a gift with Campus Points; an admin then contacts you to hand it over")
    @PostMapping("/api/users/me/gifts/redeem")
    public Map<String, Long> redeem(@CurrentUserId Long userId, @RequestBody RedeemRequest request) {
        if (request.giftId() == null || request.price() == null) {
            throw com.campusflow.common.exception.ApiException.badRequest("Thiếu quà hoặc giá.");
        }
        return Map.of("id", gifts.redeem(userId, request.giftId(), request.price(), request.key(), request.note()));
    }

    @Operation(summary = "Cancel your gift request while no admin has taken it up")
    @PostMapping("/api/users/me/gifts/redemptions/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@CurrentUserId Long userId, @PathVariable long id) {
        gifts.cancel(userId, id);
    }

    @Operation(summary = "Admin: gifts and redemption requests, open ones first")
    @GetMapping("/api/admin/gifts")
    public GiftService.AdminView admin(@RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page) {
        return gifts.forAdmin(status, page);
    }

    @Operation(summary = "Admin: add a gift to the store")
    @PostMapping("/api/admin/gifts")
    public Map<String, Long> create(@CurrentUserId Long adminId, @RequestBody GiftService.GiftInput input) {
        return Map.of("id", gifts.save(adminId, null, input));
    }

    @Operation(summary = "Admin: change or disable a gift (gifts are never deleted)")
    @PutMapping("/api/admin/gifts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@CurrentUserId Long adminId, @PathVariable long id, @RequestBody GiftService.GiftInput input) {
        gifts.save(adminId, id, input);
    }

    @Operation(summary = "Admin: take up (opens a support ticket), mark delivered, or reject (points returned)")
    @PostMapping("/api/admin/gifts/redemptions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@CurrentUserId Long adminId, @PathVariable long id, @RequestBody GiftService.Decision decision) {
        gifts.decide(adminId, id, decision);
    }
}
