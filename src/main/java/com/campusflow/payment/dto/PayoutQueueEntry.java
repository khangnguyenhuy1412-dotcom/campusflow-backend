package com.campusflow.payment.dto;

import com.campusflow.payment.entity.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Money an admin has to transfer by hand.
 *
 * @param refund          true: back to the buyer; false: to the seller
 * @param transferAmount  how much to send now (after a split, each side gets its part)
 * @param recipientId     who receives the money
 * @param account         the recipient's bank account; null when they have not added one yet
 * @param accountUsableFrom a changed account is paid to only from this moment on
 * @param openProblems    open problem reports about the deal; a payout to the seller waits for them
 * @param blockedReason   why the transfer cannot be recorded right now; null when it can
 */
public record PayoutQueueEntry(
        Long paymentId,
        String txnRef,
        Long exchangeRequestId,
        String itemTitle,
        BigDecimal amount,
        BigDecimal paidAmount,
        /** What to transfer now: the refund (or the buyer's part of a split), or the seller's payout. */
        BigDecimal transferAmount,
        PaymentStatus status,
        boolean refund,
        Long recipientId,
        String recipientName,
        String recipientEmail,
        PayoutAccountResponse account,
        Instant accountUsableFrom,
        String note,
        long openProblems,
        String blockedReason,
        Instant paidAt,
        String gatewayReference) {
}
