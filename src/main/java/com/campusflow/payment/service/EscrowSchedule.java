package com.campusflow.payment.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class EscrowSchedule {
    private final EscrowService escrow;

    @Scheduled(fixedDelayString="PT1M", initialDelayString="PT1M")
    public void run() {
        for (String ref : escrow.due()) {
            try {
                escrow.advance(ref);
            } catch (RuntimeException failure) {
                log.error("Will retry simulated escrow {} on the next run",ref,failure);
            }
        }
    }
}
