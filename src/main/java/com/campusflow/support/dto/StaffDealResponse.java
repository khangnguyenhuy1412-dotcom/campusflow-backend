package com.campusflow.support.dto;

import com.campusflow.exchange.dto.ContactInfo;
import com.campusflow.exchange.dto.ExchangeRequestResponse;
import com.campusflow.exchange.entity.DeliveryMethod;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;
import com.campusflow.payment.entity.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A reported deal as staff see it next to the conversation: both sides, the hand-over or shipping
 * progress, every payment attempt and every problem report about it.
 */
public record StaffDealResponse(
        Long id,
        ExchangeStatus status,
        Long itemId,
        String itemTitle,
        BigDecimal itemPrice,
        BigDecimal agreedPrice,
        DeliveryMethod deliveryMethod,
        Instant acceptedAt,
        Instant payBy,
        String shippingAddress,
        BigDecimal amountDue,
        ContactInfo buyer,
        Long buyerId,
        ContactInfo seller,
        Long sellerId,
        Instant paidAt,
        Instant shippedAt,
        String shippingCarrier,
        String trackingCode,
        Instant deliveredAt,
        boolean receiverObjected,
        boolean receiverConfirmed,
        ExchangeRequestResponse.ReturnInfo itemReturn,
        Instant completedAt,
        Instant createdAt,
        List<PaymentLine> payments,
        List<TicketResponse> tickets) {

    public record PaymentLine(String txnRef, PaymentProvider provider, PaymentStatus status, BigDecimal amount,
            BigDecimal paidAmount, String gatewayReference, String note, Instant createdAt, Instant paidAt,
            Instant closedAt, String payoutReference, String payoutAccount, Instant payoutAt, BigDecimal refundAmount,
            String refundReference, Instant refundedAt) {

        static PaymentLine from(Payment payment) {
            return new PaymentLine(payment.getTxnRef(), payment.getProvider(), payment.getStatus(), payment.getAmount(),
                    payment.getPaidAmount(), payment.getGatewayReference(), payment.getNote(), payment.getCreatedAt(),
                    payment.getPaidAt(), payment.getClosedAt(), payment.getPayoutReference(), payment.getPayoutAccount(),
                    payment.getPayoutAt(), payment.getRefundAmount(), payment.getRefundReference(), payment.getRefundedAt());
        }
    }

    public static StaffDealResponse from(ExchangeRequest deal, List<Payment> payments, List<TicketResponse> tickets) {
        return new StaffDealResponse(
                deal.getId(),
                deal.getStatus(),
                deal.getItem().getId(),
                deal.getItem().getTitle(),
                deal.getItem().getPrice(),
                deal.getAgreedPrice(),
                deal.getDeliveryMethod(),
                deal.getAcceptedAt(),
                deal.getPayBy(),
                deal.getShippingAddress(),
                deal.amountDue(),
                ContactInfo.from(deal.getRequester()),
                deal.getRequester().getId(),
                ContactInfo.from(deal.getOwner()),
                deal.getOwner().getId(),
                deal.getPaidAt(),
                deal.getShippedAt(),
                deal.getShippingCarrier(),
                deal.getTrackingCode(),
                deal.getDeliveredAt(),
                deal.isReceiverObjected(),
                deal.isReceiverConfirmed(),
                ExchangeRequestResponse.ReturnInfo.from(deal),
                deal.getCompletedAt(),
                deal.getCreatedAt(),
                payments.stream().map(PaymentLine::from).toList(),
                tickets);
    }
}
