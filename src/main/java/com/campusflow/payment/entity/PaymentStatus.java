package com.campusflow.payment.entity;

public enum PaymentStatus {
    /** Waiting for the buyer to finish on the gateway page. */
    PENDING,
    /** Paid; the money is held until the hand-over is confirmed. */
    PAID,
    /** Hand-over confirmed and real money is held: waiting for an admin to pay the seller out. */
    RELEASE_PENDING,
    /** Hand-over confirmed: released to the seller. */
    SETTLED,
    /**
     * Real money arrived but must go back to the buyer: the deal was cancelled after paying, the
     * money arrived after the deal ended, or the amount did not match. Waiting for an admin.
     */
    REFUND_PENDING,
    /** The deal was cancelled after paying: returned to the buyer. */
    REFUNDED,
    /** The gateway reported a failure (e.g. card declined). */
    FAILED,
    /** The buyer did not finish paying in time. */
    EXPIRED
}
