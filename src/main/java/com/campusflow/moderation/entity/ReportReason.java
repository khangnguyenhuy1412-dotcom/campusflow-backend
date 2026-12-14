package com.campusflow.moderation.entity;

/** Why something was reported. */
public enum ReportReason {
    SCAM,
    PROHIBITED_ITEM,
    INAPPROPRIATE,
    SPAM,
    HARASSMENT,
    /** Counterfeit or fake branded goods. */
    COUNTERFEIT,
    /** A review the reviewed person says is false (asked through review mediation). */
    FALSE_REVIEW,
    /** Someone demands money or favours to change or remove a review. */
    REVIEW_EXTORTION,
    OTHER
}
