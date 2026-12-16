package com.campusflow.exchange.dto;

import com.campusflow.exchange.entity.DeliveryMethod;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.user.dto.UserSummaryResponse;
import java.time.Instant;
import com.campusflow.exchange.entity.OfferParty;
import com.campusflow.exchange.entity.ReturnReason;
import java.math.BigDecimal;

/**
 * @param counterpartContact email/phone of the other party; null unless the request
 *                           is ACCEPTED or COMPLETED, to protect users' privacy
 */
public record ExchangeRequestResponse(
        Long id,
        ExchangeStatus status,
        String message,
        ItemSummaryResponse item,
        ItemSummaryResponse offeredItem,
        UserSummaryResponse requester,
        UserSummaryResponse owner,
        ContactInfo counterpartContact,
        /** When the giver marked the item as handed over; null until then (and again after an objection). */
        Instant deliveredAt,
        /** The receiver said they did not get the item; the deal no longer completes by itself. */
        boolean receiverObjected,
        /** The receiver confirmed receipt themselves, rather than the deal completing automatically. */
        boolean receiverConfirmed,
        BigDecimal offerPrice,
        OfferParty offerBy,
        BigDecimal agreedPrice,
        DeliveryMethod deliveryMethod,
        /** Only for the buyer, and for the seller while the deal is open (hidden once it ended). */
        String shippingAddress,
        /** What the buyer pays online (the agreed price; shipping is paid to the courier). */
        BigDecimal amountDue,
        Instant acceptedAt,
        /** Deals that must be prepaid are cancelled if not paid by then. */
        Instant payBy,
        /** When the buyer's online payment arrived. */
        Instant paidAt,
        Instant shippedAt,
        String shippingCarrier,
        String trackingCode,
        /** The receiver chose to send the item back; null when they did not. */
        ReturnInfo itemReturn,
        /** When the receiver accepted the item (or the deal completed by itself). */
        Instant completedAt,
        Instant createdAt,
        Instant updatedAt) {

    public static ExchangeRequestResponse from(ExchangeRequest request, Long viewerId) {
        boolean shareContact = request.getStatus() == ExchangeStatus.ACCEPTED
                || request.getStatus() == ExchangeStatus.COMPLETED;
        boolean showAddress = request.isRequester(viewerId) || request.getStatus().isActive();
        return new ExchangeRequestResponse(
                request.getId(),
                request.getStatus(),
                request.getMessage(),
                ItemSummaryResponse.from(request.getItem()),
                request.getOfferedItem() == null ? null : ItemSummaryResponse.from(request.getOfferedItem()),
                UserSummaryResponse.from(request.getRequester()),
                UserSummaryResponse.from(request.getOwner()),
                shareContact ? ContactInfo.from(request.counterpartOf(viewerId)) : null,
                request.getDeliveredAt(),
                request.isReceiverObjected(),
                request.isReceiverConfirmed(),
                request.getOfferPrice(),
                request.getOfferBy(),
                request.getAgreedPrice(),
                request.getDeliveryMethod(),
                showAddress ? request.getShippingAddress() : null,
                request.amountDue(),
                request.getAcceptedAt(),
                request.getPayBy(),
                request.getPaidAt(),
                request.getShippedAt(),
                request.getShippingCarrier(),
                request.getTrackingCode(),
                ReturnInfo.from(request),
                request.getCompletedAt(),
                request.getCreatedAt(),
                request.getUpdatedAt());
    }

    /**
     * A return in progress: the receiver sends the item back at their own cost, the giver confirms it
     * came back and the receiver is refunded (or the giver disputes it and staff decide).
     */
    public record ReturnInfo(Instant requestedAt, ReturnReason reason, String reasonLabel, String note,
            Instant sentAt, String carrier, String trackingCode, Instant disputedAt, String disputeNote) {

        public static ReturnInfo from(ExchangeRequest request) {
            if (request.getReturnRequestedAt() == null) {
                return null;
            }
            return new ReturnInfo(request.getReturnRequestedAt(), request.getReturnReason(),
                    request.getReturnReason() == null ? null : request.getReturnReason().label(), request.getReturnNote(),
                    request.getReturnSentAt(), request.getReturnCarrier(), request.getReturnTrackingCode(),
                    request.getReturnDisputedAt(), request.getReturnDisputeNote());
        }
    }
}
