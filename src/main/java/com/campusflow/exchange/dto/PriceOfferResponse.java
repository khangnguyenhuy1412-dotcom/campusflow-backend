package com.campusflow.exchange.dto;

import com.campusflow.exchange.entity.PriceOffer;
import java.math.BigDecimal;
import java.time.Instant;

public record PriceOfferResponse(BigDecimal amount, boolean byOwner, Instant createdAt) {

    public static PriceOfferResponse from(PriceOffer offer) {
        return new PriceOfferResponse(offer.getAmount(), offer.isByOwner(), offer.getCreatedAt());
    }
}
