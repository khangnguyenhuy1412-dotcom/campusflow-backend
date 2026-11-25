package com.campusflow.payment.dto;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;
import com.campusflow.payment.entity.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * A payment as one participant sees it.
 *
 * @param payer       true when the viewer is the buyer
 * @param checkoutUrl where the buyer finishes paying; only for the buyer while the payment is pending
 */
public record PaymentResponse(
        Long id,
        Long exchangeRequestId,
        Long itemId,
        String itemTitle,
        BigDecimal amount,
        PaymentProvider provider,
        PaymentStatus status,
        String txnRef,
        boolean payer,
        String payerName,
        String payeeName,
        String checkoutUrl,
        Instant createdAt,
        Instant expiresAt,
        Instant paidAt,
        Instant closedAt) {

    public static PaymentResponse from(Payment payment, Long viewerId, String checkoutUrl) {
        boolean viewerPays = payment.isPayer(viewerId);
        return new PaymentResponse(
                payment.getId(),
                payment.getExchangeRequest().getId(),
                payment.getExchangeRequest().getItem().getId(),
                payment.getExchangeRequest().getItem().getTitle(),
                payment.getAmount(),
                payment.getProvider(),
                payment.getStatus(),
                payment.getTxnRef(),
                viewerPays,
                payment.getPayer().getFullName(),
                payment.getPayee().getFullName(),
                viewerPays && payment.getStatus() == PaymentStatus.PENDING ? checkoutUrl : null,
                payment.getCreatedAt(),
                payment.getExpiresAt(),
                payment.getPaidAt(),
                payment.getClosedAt());
    }
}
