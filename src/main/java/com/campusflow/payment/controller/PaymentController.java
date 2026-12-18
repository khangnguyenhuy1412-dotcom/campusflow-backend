package com.campusflow.payment.controller;

import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.payment.dto.MockPaymentResultRequest;
import com.campusflow.payment.dto.PaymentResponse;
import com.campusflow.payment.service.PaymentService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Optional online payment for accepted SALE deals (escrow: held until the QR hand-over, refunded if
 * the deal is cancelled). The demo uses a simulated gateway; no real money moves.
 */
@Tag(name = "Payments", description = "Pay for a deal online (simulated gateway, escrow until hand-over)")
@RestController
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @Operation(summary = "Buyer starts (or resumes) paying for an accepted SALE deal; returns where to pay")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping("/api/exchange-requests/{id}/payment")
    public PaymentResponse start(@CurrentUserId Long userId, @PathVariable Long id) {
        return paymentService.start(userId, id);
    }

    @Operation(summary = "Latest payment of a deal (204 when nobody paid online)")
    @GetMapping("/api/exchange-requests/{id}/payment")
    public ResponseEntity<PaymentResponse> latest(@CurrentUserId Long userId, @PathVariable Long id) {
        return paymentService.latestFor(userId, id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "One payment by its reference (buyer or seller)")
    @GetMapping("/api/payments/{txnRef}")
    public PaymentResponse get(@CurrentUserId Long userId, @PathVariable String txnRef) {
        return paymentService.get(userId, txnRef);
    }

    @Operation(summary = "Legacy simulated checkout only (payments started before escrow integration)")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping("/api/payments/{txnRef}/mock-result")
    public PaymentResponse mockResult(@CurrentUserId Long userId, @PathVariable String txnRef,
            @Valid @RequestBody MockPaymentResultRequest request) {
        return paymentService.completeMock(userId, txnRef, request.success());
    }

    @Operation(summary = "Your payments as buyer or seller, newest first")
    @GetMapping("/api/users/me/payments")
    public PageResponse<PaymentResponse> history(@CurrentUserId Long userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return paymentService.history(userId, page, size);
    }
}
