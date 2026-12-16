package com.campusflow.exchange.controller;

import com.campusflow.exchange.dto.StaffReturnEntry;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The staff queue of returns, separate from the support inbox. Disputed returns (the seller says the
 * item came back wrong) wait here for a decision; the money stays held, outside the payout queue.
 * Access to /api/moderation/** is limited to ROLE_MODERATOR and ROLE_ADMIN in SecurityConfig.
 */
@Tag(name = "Moderation")
@RestController
@RequiredArgsConstructor
public class StaffReturnController {

    private static final int MAX_ROWS = 200;

    private final ExchangeRequestRepository exchangeRepository;

    @Operation(summary = "Open returns: disputed=true (default) waits for staff, false is still with the seller")
    @GetMapping("/api/moderation/returns")
    @Transactional(readOnly = true)
    public List<StaffReturnEntry> returns(@RequestParam(defaultValue = "true") boolean disputed) {
        return exchangeRepository.findOpenReturns(disputed, PageRequest.of(0, MAX_ROWS)).stream()
                .map(StaffReturnEntry::from)
                .toList();
    }
}
