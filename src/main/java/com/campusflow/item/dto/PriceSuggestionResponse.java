package com.campusflow.item.dto;

import java.math.BigDecimal;

/**
 * Reference prices for a new SALE listing, from similar second-hand items on CampusFlow.
 *
 * @param basis          COMPLETED: only prices people actually paid; MIXED: too few sales, current
 *                       listings were added; NONE: not enough data (all prices null)
 * @param sameCondition  false when the condition filter was dropped because there were too few items
 * @param completedCount how many completed sales were used
 * @param listedCount    how many open listings were used
 */
public record PriceSuggestionResponse(
        String basis,
        boolean sameCondition,
        int completedCount,
        int listedCount,
        BigDecimal min,
        BigDecimal p25,
        BigDecimal median,
        BigDecimal p75,
        BigDecimal max) {

    public static PriceSuggestionResponse none() {
        return new PriceSuggestionResponse("NONE", false, 0, 0, null, null, null, null, null);
    }
}
