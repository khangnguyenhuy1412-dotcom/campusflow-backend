package com.campusflow.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.campusflow.exchange.service.ExchangeAutoCompleteJob;
import com.campusflow.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * During a blue-green deploy two app instances share one database for a short while: a scheduled job
 * must run on only one of them.
 */
class SchedulerLockIntegrationTest extends IntegrationTest {

    private static final String JOB = "exchange-auto-complete";

    @Autowired
    private ExchangeAutoCompleteJob job;

    /**
     * Releases the lock as a finished run would. The row is kept, never deleted: ShedLock remembers
     * which lock rows it created and from then on only updates them, as in production.
     */
    @BeforeEach
    void releaseLock() {
        jdbcTemplate.update("""
                INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
                VALUES (?, UTC_TIMESTAMP(3) - INTERVAL 1 SECOND, UTC_TIMESTAMP(3), 'released')
                ON DUPLICATE KEY UPDATE lock_until = VALUES(lock_until), locked_by = VALUES(locked_by)""", JOB);
    }

    private String lockedBy() {
        return jdbcTemplate.queryForObject("SELECT locked_by FROM shedlock WHERE name = ?", String.class, JOB);
    }

    @Test
    void aRunTakesTheLockForAtLeastOneMinute() {
        job.run();

        assertThat(lockedBy()).isNotEqualTo("released");
        Integer heldSeconds = jdbcTemplate.queryForObject(
                "SELECT TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(3), lock_until) FROM shedlock WHERE name = ?",
                Integer.class, JOB);
        assertThat(heldSeconds).isBetween(50, 60);
    }

    @Test
    void skipsTheRunWhileTheOtherInstanceHoldsTheLock() {
        jdbcTemplate.update("""
                UPDATE shedlock SET lock_until = UTC_TIMESTAMP(3) + INTERVAL 10 MINUTE, locked_by = 'app-green'
                WHERE name = ?""", JOB);

        job.run();

        assertThat(lockedBy()).isEqualTo("app-green");
    }
}
