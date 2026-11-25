package com.campusflow.exchange.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;

/**
 * @param itemId        the item the requester wants
 * @param offeredItemId one of the requester's own items, required for EXCHANGE listings only
 * @param offerPrice    optional price proposal (VND) below the listing price, SALE listings only
 */
public record CreateExchangeRequest(
        @NotNull Long itemId,
        Long offeredItemId,
        @Size(max = 1000) String message,
        @DecimalMin("1000") @DecimalMax("999999999") @Digits(integer = 9, fraction = 0) BigDecimal offerPrice) {
}
