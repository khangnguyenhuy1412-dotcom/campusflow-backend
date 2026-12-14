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
 * @param paidAmount  what actually arrived (real-money providers report it)
 * @param note        why the money waits for an admin (refund reasons); null otherwise
 * @param qrCode      VietQR content to show as a QR code in the app; only for the buyer while pending
 * @param payoutReference bank reference of the admin's transfer once the money was refunded or paid out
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
        String qrCode,
        BigDecimal paidAmount,
        String note,
        String payoutReference,
        Instant payoutAt,
        /** Set when staff split the money: the part refunded to the buyer. */
        BigDecimal refundAmount,
        String refundReference,
        Instant refundedAt,
        Instant createdAt,
        Instant expiresAt,
        Instant paidAt,
        Instant closedAt) {

    public static PaymentResponse from(Payment payment, Long viewerId) {
        boolean viewerPays = payment.isPayer(viewerId);
        boolean payable = viewerPays && payment.getStatus() == PaymentStatus.PENDING;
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
                payable ? payment.getCheckoutUrl() : null,
                payable ? payment.getQrCode() : null,
                payment.getPaidAmount(),
                payment.getNote(),
                payment.getPayoutReference(),
                payment.getPayoutAt(),
                payment.getRefundAmount(),
                payment.getRefundReference(),
                payment.getRefundedAt(),
                payment.getCreatedAt(),
                payment.getExpiresAt(),
                payment.getPaidAt(),
                payment.getClosedAt());
    }
}
