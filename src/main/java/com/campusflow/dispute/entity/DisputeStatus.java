package com.campusflow.dispute.entity;

public enum DisputeStatus {
    OPEN,
    /** The buyer was right (e.g. counterfeit): with an escrow payment, the money goes back to them. */
    RESOLVED_FOR_BUYER,
    /** The complaint was not supported by the evidence. */
    RESOLVED_FOR_SELLER
}
