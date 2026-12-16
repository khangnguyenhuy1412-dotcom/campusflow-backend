package com.campusflow.trust.dto;

import java.time.Instant;

/**
 * How reliable someone is as a trading partner, shown to the other side of a deal.
 *
 * @param completedDeals      deals completed as buyer or seller
 * @param recentStrikes       strikes counted in the last 30 days (shown to the other side; never block on their own)
 * @param cancelledAfterAccept times they cancelled a deal after it was agreed (all time, pardons excluded)
 * @param warnings            staff warnings (all time)
 * @param recentReturns       items they sent back as the receiver in the last 30 days (shown, never blocking)
 * @param returns             items they sent back as the receiver (all time)
 * @param newAccount          joined less than 7 days ago, or never completed a deal
 * @param tradingBlockedUntil set while staff have blocked their trading
 */
public record TrustSummary(
        long completedDeals,
        long recentStrikes,
        long cancelledAfterAccept,
        long warnings,
        long recentReturns,
        long returns,
        Instant memberSince,
        boolean newAccount,
        Instant tradingBlockedUntil) {
}
