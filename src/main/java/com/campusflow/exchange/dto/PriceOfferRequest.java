package com.campusflow.exchange.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** A counter-offer in VND (whole numbers). */
public record PriceOfferRequest(
        @NotNull @DecimalMin("1000") @DecimalMax("999999999") @Digits(integer = 9, fraction = 0) BigDecimal amount) {
}
