package com.campusflow.exchange.dto;

import com.campusflow.exchange.entity.DeliveryMethod;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * @param itemId          the item the requester wants
 * @param offeredItemId   one of the requester's own items, EXCHANGE listings only and optional (the requester may describe the offer in the message instead)
 * @param offerPrice      optional price proposal (VND) below the listing price, SALE listings only
 * @param deliveryMethod  MEETUP (default) or SHIPPING (priced SALE listings only, paid online)
 * @param shippingAddress recipient name, phone and address; required for SHIPPING
 */
public record CreateExchangeRequest(
        @NotNull Long itemId,
        Long offeredItemId,
        @Size(max = 1000) String message,
        @DecimalMin("1000") @DecimalMax("999999999") @Digits(integer = 9, fraction = 0) BigDecimal offerPrice,
        DeliveryMethod deliveryMethod,
        @Size(max = 500) String shippingAddress) {

    /** A meetup request (the usual case). */
    public CreateExchangeRequest(Long itemId, Long offeredItemId, String message, BigDecimal offerPrice) {
        this(itemId, offeredItemId, message, offerPrice, null, null);
    }
}
