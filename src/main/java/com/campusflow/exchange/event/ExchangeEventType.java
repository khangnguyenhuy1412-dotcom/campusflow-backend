package com.campusflow.exchange.event;

public enum ExchangeEventType {
    /** A user sent a request for an item. */
    REQUESTED,
    ACCEPTED,
    /** The owner rejected the request. */
    REJECTED,
    /** Rejected by the system because the item went to someone else. */
    AUTO_REJECTED,
    /** The requester or owner cancelled. */
    CANCELLED,
    /** Cancelled by the system because the offered item is no longer available. */
    AUTO_CANCELLED,
    /** Cancelled because the wanted item was removed by a moderator (or deleted). */
    ITEM_REMOVED,
    /** The giver said the item was handed over; the receiver has to confirm. */
    DELIVERED,
    /** The receiver said they did not get the item. */
    NOT_RECEIVED,
    /** The receiver confirmed receipt, or the system completed the deal after the confirmation window. */
    COMPLETED,
    /** One side proposed a new price during negotiation. */
    COUNTER_OFFERED,
    /** The seller sent the item and entered the tracking code; the buyer has to confirm on arrival. */
    SHIPPED,
    /** Cancelled by the system: the buyer paid but the seller did not ship in time (the buyer is refunded). */
    SHIP_OVERDUE,
    /** Cancelled by the system: the buyer did not pay a prepaid deal in time (counts as a strike). */
    PAYMENT_OVERDUE,
    /** An accepted meetup deal has not moved for a week: both sides are reminded (no status change). */
    STALE_REMINDER,
    /** Cancelled by the system: nobody moved the meetup deal forward even after the reminder. */
    STALE_CANCELLED,
    /** Staff ended a disputed deal for the buyer: cancelled, a held payment is refunded. */
    STAFF_CANCELLED,
    /** Staff ended a disputed deal for the seller: completed, a held payment is released. */
    STAFF_COMPLETED,
    /** The receiver chose to send the item back instead of accepting it. */
    RETURN_REQUESTED,
    /** The receiver sent the item back (or handed it back); the giver has to confirm. */
    RETURN_SENT,
    /** The giver says the item came back wrong or damaged; staff decide. */
    RETURN_DISPUTED,
    /** The giver got the item back (or did not answer in time): cancelled, the buyer is refunded. */
    RETURNED;

    /** The deal ended without the item changing hands; money held for it goes back to the buyer. */
    public boolean endsWithoutHandover() {
        return this == CANCELLED || this == AUTO_CANCELLED || this == ITEM_REMOVED || this == SHIP_OVERDUE
                || this == STAFF_CANCELLED || this == PAYMENT_OVERDUE || this == STALE_CANCELLED || this == RETURNED;
    }

    /** The deal completed; money held for it goes to the seller. */
    public boolean completesDeal() {
        return this == COMPLETED || this == STAFF_COMPLETED;
    }
}
