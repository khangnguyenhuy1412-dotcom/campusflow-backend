package com.campusflow.trust.entity;

/** Why a strike was recorded. Automatic ones come from the deal itself; the rest are staff decisions. */
public enum StrikeKind {
    /** The buyer cancelled after the seller had accepted (the item was reserved for nothing). */
    BUYER_CANCELLED_AFTER_ACCEPT,
    /** The seller cancelled after accepting. */
    SELLER_CANCELLED_AFTER_ACCEPT,
    /** The buyer did not pay within the pay window of a prepaid deal. */
    PAYMENT_OVERDUE,
    /** The seller did not ship a paid deal in time. */
    SHIP_OVERDUE,
    /** Staff confirmed bad behaviour after a report (no-show, bad faith, false complaint...). */
    STAFF_CONFIRMED,
    /** Staff warning: recorded and shown, but it does not count towards a block. */
    WARNING
}
