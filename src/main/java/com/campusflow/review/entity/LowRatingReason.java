package com.campusflow.review.entity;

/** What went wrong, required for a 1-2 star review. */
public enum LowRatingReason {
    /** Did not come to the meeting or bailed on the deal. */
    NO_SHOW,
    NOT_AS_DESCRIBED,
    DAMAGED_OR_FAKE,
    /** Slow or impossible to reach. */
    UNRESPONSIVE,
    RUDE,
    PAYMENT_ISSUE,
    OTHER;

    /** Complaints about the item itself, which a receiver normally reports before confirming receipt. */
    public boolean aboutTheItem() {
        return this == NOT_AS_DESCRIBED || this == DAMAGED_OR_FAKE;
    }
}
