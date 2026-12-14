package com.campusflow.payment.event;

import com.campusflow.payment.entity.Payment;

/** Published inside the payment transaction, so listeners roll back with it. */
public record PaymentEvent(Payment payment, Type type) {

    public enum Type {
        /** The buyer's money arrived and is held for the deal. */
        RECEIVED,
        /** Money has to go back to the buyer; an admin transfers it by hand. */
        REFUND_PENDING,
        /** An admin refunded the buyer (all of it, or their part of a split). */
        REFUND_SENT,
        /** An admin paid the seller. */
        PAYOUT_SENT
    }
}
