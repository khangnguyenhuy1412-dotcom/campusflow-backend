package com.campusflow.trust.dto;

import java.time.Instant;

/**
 * How reliable someone is as a trading partner, shown to the other side of a deal.
 *
 * @param completedDeals      deals completed as buyer or seller
 * @param recentStrikes       strikes counted in the last 30 days (3 lead to a temporary block)
 * @param cancelledAfterAccept times they cancelled a deal after it was agreed (all time, pardons excluded)
 * @param warnings            staff warnings (all time)
 * @param newAccount          joined less than 7 days ago, or never completed a deal
 * @param tradingBlockedUntil set while they cannot trade
 */
public record TrustSummary(
        long completedDeals,
        long recentStrikes,
        long cancelledAfterAccept,
        long warnings,
        Instant memberSince,
        boolean newAccount,
        Instant tradingBlockedUntil) {
}
