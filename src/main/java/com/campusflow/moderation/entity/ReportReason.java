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
    OTHER
}
