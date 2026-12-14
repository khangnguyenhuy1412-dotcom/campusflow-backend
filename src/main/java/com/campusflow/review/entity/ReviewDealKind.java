package com.campusflow.review.entity;

/**
 * How the deal behind a review was verified. Deals paid through CampusFlow involve real money moving
 * through the platform, so they are much harder to fake between friends than an in-person hand-over.
 */
public enum ReviewDealKind {
    /** Paid through CampusFlow and the receiver confirmed receipt. */
    VIA_CAMPUSFLOW(1.0),
    /** Met in person and the receiver confirmed receipt. */
    IN_PERSON(0.5),
    /** Completed automatically because the receiver never answered. */
    UNCONFIRMED(0.25);

    private final double weight;

    ReviewDealKind(double weight) {
        this.weight = weight;
    }

    public double weight() {
        return weight;
    }
}
