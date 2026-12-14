package com.campusflow.trust.dto;

import com.campusflow.trust.entity.DealStrike;
import com.campusflow.trust.entity.StrikeKind;
import java.time.Instant;

public record StrikeResponse(
        Long id,
        StrikeKind kind,
        boolean counts,
        String note,
        Long exchangeRequestId,
        String createdByName,
        Instant createdAt,
        Instant pardonedAt) {

    public static StrikeResponse from(DealStrike strike) {
        return new StrikeResponse(strike.getId(), strike.getKind(), strike.isCounts(), strike.getNote(),
                strike.getExchangeRequest() == null ? null : strike.getExchangeRequest().getId(),
                strike.getCreatedBy() == null ? null : strike.getCreatedBy().getFullName(),
                strike.getCreatedAt(), strike.getPardonedAt());
    }
}
