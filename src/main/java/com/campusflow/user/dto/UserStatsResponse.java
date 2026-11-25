package com.campusflow.user.dto;

import java.math.BigDecimal;

/**
 * The logged-in student's own numbers for the "Thống kê" page.
 *
 * @param listingsByStatus  counts per listing status (AVAILABLE, IN_TRANSACTION, COMPLETED, HIDDEN, REMOVED)
 * @param totalViews        detail-page views of all their listings
 * @param totalFavorites    how often other students saved their listings
 * @param exchangesAsOwner  completed exchanges where they gave/sold an item
 * @param exchangesAsRequester completed exchanges where they received/bought an item
 */
public record UserStatsResponse(
        ListingCounts listingsByStatus,
        long totalViews,
        long totalFavorites,
        long exchangesAsOwner,
        long exchangesAsRequester,
        BigDecimal reputationScore,
        int reviewCount) {

    public record ListingCounts(long available, long inTransaction, long completed, long hidden, long removed) {
    }
}
