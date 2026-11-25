package com.campusflow.payment.entity;

public enum PaymentStatus {
    /** Waiting for the buyer to finish on the gateway page. */
    PENDING,
    /** Paid; the money is held until the hand-over is confirmed. */
    PAID,
    /** Hand-over confirmed: released to the seller. */
    SETTLED,
    /** The deal was cancelled after paying: returned to the buyer. */
    REFUNDED,
    /** The gateway reported a failure (e.g. card declined). */
    FAILED,
    /** The buyer did not finish paying in time. */
    EXPIRED
}
