package com.campusflow.exchange.dto;

import com.campusflow.exchange.entity.DeliveryMethod;
import com.campusflow.exchange.entity.ExchangeRequest;
import java.math.BigDecimal;
import java.time.Instant;

/** One return in the staff queue; the full deal, photos and decision form open from its id. */
public record StaffReturnEntry(
        Long dealId,
        String itemTitle,
        Long buyerId,
        String buyerName,
        Long sellerId,
        String sellerName,
        DeliveryMethod deliveryMethod,
        BigDecimal amountHeld,
        ExchangeRequestResponse.ReturnInfo itemReturn) {

    public static StaffReturnEntry from(ExchangeRequest deal) {
        return new StaffReturnEntry(deal.getId(), deal.getItem().getTitle(), deal.getRequester().getId(),
                deal.getRequester().getFullName(), deal.getOwner().getId(), deal.getOwner().getFullName(),
                deal.getDeliveryMethod(), deal.getPaidAt() == null ? null : deal.amountDue(),
                ExchangeRequestResponse.ReturnInfo.from(deal));
    }
}
