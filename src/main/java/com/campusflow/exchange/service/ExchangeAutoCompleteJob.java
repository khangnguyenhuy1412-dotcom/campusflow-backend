package com.campusflow.exchange.service;

import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Completes deals whose receiver never answered the giver's "delivered" mark in time, and cancels
 * paid shipping deals the seller never shipped (the buyer is refunded).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExchangeAutoCompleteJob {

    private final ExchangeService exchangeService;

    @Scheduled(fixedDelayString = "${app.exchanges.auto-complete-check-every}",
            initialDelayString = "${app.exchanges.auto-complete-check-every}")
    @SchedulerLock(name = "exchange-auto-complete", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void run() {
        int completed = exchangeService.completeUnanswered(Instant.now());
        if (completed > 0) {
            log.info("Auto-completed {} deal(s) whose receiver did not answer in time", completed);
        }
        int cancelled = exchangeService.cancelUnshipped(Instant.now());
        if (cancelled > 0) {
            log.info("Cancelled {} paid shipping deal(s) the seller did not ship in time", cancelled);
        }
        int unpaid = exchangeService.cancelUnpaid(Instant.now());
        if (unpaid > 0) {
            log.info("Cancelled {} deal(s) the buyer did not pay in time", unpaid);
        }
        int stale = exchangeService.handleStale(Instant.now());
        if (stale > 0) {
            log.info("Reminded or cancelled {} stale meetup deal(s)", stale);
        }
        int returned = exchangeService.refundUnconfirmedReturns(Instant.now());
        if (returned > 0) {
            log.info("Refunded {} return(s) the seller did not confirm in time", returned);
        }
    }
}
