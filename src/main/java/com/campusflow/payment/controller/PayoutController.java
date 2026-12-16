package com.campusflow.payment.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.payment.dto.PayoutAccountRequest;
import com.campusflow.payment.dto.PayoutAccountResponse;
import com.campusflow.payment.dto.PayoutDoneRequest;
import com.campusflow.payment.dto.PayoutQueueEntry;
import com.campusflow.payment.service.PayoutService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where users receive refunds and sale payouts, and the admins' queue of money to transfer by hand
 * (/api/admin/** is admin-only in SecurityConfig).
 */
@Tag(name = "Payouts", description = "Payout bank account and the admin queue of refunds and payouts")
@RestController
@RequiredArgsConstructor
public class PayoutController {

    private final PayoutService payoutService;

    @Operation(summary = "Your bank account for refunds and payouts (204 when none)")
    @GetMapping("/api/users/me/payout-account")
    public ResponseEntity<PayoutAccountResponse> myAccount(@CurrentUserId Long userId) {
        return payoutService.myAccount(userId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Add or change your bank account; the holder is your own name, changes apply after 24h")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PutMapping("/api/users/me/payout-account")
    public PayoutAccountResponse saveMyAccount(@CurrentUserId Long userId, @Valid @RequestBody PayoutAccountRequest request) {
        return payoutService.saveMyAccount(userId, request);
    }

    @Operation(summary = "Admin: money to transfer by hand; type=refund (to buyers) or payout (to sellers)")
    @GetMapping("/api/admin/payouts")
    public List<PayoutQueueEntry> queue(@RequestParam(defaultValue = "refund") String type) {
        return payoutService.queue(!"payout".equalsIgnoreCase(type));
    }

    @Operation(summary = "Admin: payouts on hold while a problem about the deal is open (cannot be paid yet)")
    @GetMapping("/api/admin/payouts/held")
    public List<PayoutQueueEntry> held() {
        return payoutService.held();
    }

    @Operation(summary = "Admin: how many refunds and payouts are waiting")
    @GetMapping("/api/admin/payouts/count")
    public Map<String, Long> count() {
        return Map.of("waiting", payoutService.waitingCount());
    }

    @Operation(summary = "Admin: record a finished manual transfer with its bank reference")
    @PostMapping("/api/admin/payouts/{paymentId}/done")
    public PayoutQueueEntry done(@CurrentUserId Long adminId, @PathVariable Long paymentId,
            @Valid @RequestBody PayoutDoneRequest request) {
        return payoutService.markDone(adminId, paymentId, request.reference());
    }
}
