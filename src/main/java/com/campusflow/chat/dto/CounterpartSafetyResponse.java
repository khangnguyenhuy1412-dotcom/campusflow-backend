package com.campusflow.chat.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Trust signals about the other person in a chat.
 *
 * @param newAccount    registered less than two weeks ago
 * @param verifiedDeals completed deals whose receiver confirmed receipt themselves
 */
public record CounterpartSafetyResponse(boolean newAccount, Instant joinedAt, int verifiedDeals, int reviewCount,
        BigDecimal reputationScore) {
}
