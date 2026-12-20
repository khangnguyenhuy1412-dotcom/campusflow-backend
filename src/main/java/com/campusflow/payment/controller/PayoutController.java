package com.campusflow.payment.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.payment.dto.PayoutAccountRequest;
import com.campusflow.payment.dto.PayoutAccountResponse;
import com.campusflow.payment.service.PayoutService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The bank account wallet withdrawals are paid into (the withdrawals themselves: WalletController). */
@Tag(name = "Payouts", description = "Payout bank account for wallet withdrawals")
@RestController
@RequiredArgsConstructor
public class PayoutController {

    private final PayoutService payoutService;

    @Operation(summary = "Your bank account for wallet withdrawals (204 when none)")
    @GetMapping("/api/users/me/payout-account")
    public ResponseEntity<PayoutAccountResponse> myAccount(@CurrentUserId Long userId) {
        return payoutService.myAccount(userId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Add or change your bank account; the holder is your own name, changes apply after the cooling-off")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PutMapping("/api/users/me/payout-account")
    public PayoutAccountResponse saveMyAccount(@CurrentUserId Long userId, @Valid @RequestBody PayoutAccountRequest request) {
        return payoutService.saveMyAccount(userId, request);
    }
}
