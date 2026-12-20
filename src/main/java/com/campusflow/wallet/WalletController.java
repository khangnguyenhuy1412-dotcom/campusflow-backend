package com.campusflow.wallet;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The user's wallet and withdrawals; the admin's withdrawal queue lives under /api/admin (admins only). */
@Tag(name = "Wallet")
@RestController
@RequiredArgsConstructor
public class WalletController {

    private final WalletService wallet;
    private final WalletQueries queries;

    @Operation(summary = "Your wallet: balance, money still held for deals, withdrawals and ledger (20 per page)")
    @GetMapping("/api/users/me/wallet")
    public WalletQueries.MemberView mine(@CurrentUserId Long userId, @RequestParam(defaultValue = "0") int page) {
        return queries.member(userId, page);
    }

    @Operation(summary = "Withdraw to your payout account; send a fresh random key per click so a retry is not paid twice")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping("/api/users/me/wallet/withdrawals")
    public Map<String, Long> withdraw(@CurrentUserId Long userId, @RequestBody WalletService.WithdrawRequest request) {
        return Map.of("id", wallet.requestWithdrawal(userId, request));
    }

    @Operation(summary = "Cancel your withdrawal while no admin has taken it up")
    @PostMapping("/api/users/me/wallet/withdrawals/{id}/cancel")
    public void cancel(@CurrentUserId Long userId, @PathVariable long id) {
        wallet.cancel(userId, id);
    }

    @Operation(summary = "Admin: money overview and withdrawals, open ones first")
    @GetMapping("/api/admin/finance")
    public WalletQueries.AdminView admin(@RequestParam(defaultValue = "0") int page, @RequestParam(required = false) String state) {
        return queries.admin(page, state);
    }

    @Operation(summary = "Admin: take up (PROCESSING), reject, then mark paid (COMPLETED + bank reference), failed or to check")
    @PostMapping("/api/admin/finance/withdrawals/{id}")
    public void decide(@CurrentUserId Long adminId, @PathVariable long id, @RequestBody WalletService.Decision decision) {
        wallet.decide(adminId, id, decision);
    }
}
