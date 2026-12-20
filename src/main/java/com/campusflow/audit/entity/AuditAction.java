package com.campusflow.audit.entity;

/** Moderation and administration actions that are recorded in the audit log. */
public enum AuditAction {
    REPORT_RESOLVED,
    REPORT_DISMISSED,
    ITEM_REMOVED,
    ITEM_RESTORED,
    REVIEW_HIDDEN,
    REVIEW_RESTORED,
    COMMENT_HIDDEN,
    COMMENT_RESTORED,
    USER_BANNED,
    USER_UNBANNED,
    MODERATOR_GRANTED,
    MODERATOR_REVOKED,
    CATEGORY_CREATED,
    CATEGORY_UPDATED,
    CATEGORY_DELETED,
    UNIVERSITY_CREATED,
    UNIVERSITY_UPDATED,
    UNIVERSITY_DELETED,
    KEYWORD_ADDED,
    KEYWORD_DELETED,
    MEETUP_SPOT_ADDED,
    MEETUP_SPOT_DELETED,
    DISPUTE_RESOLVED,
    DEAL_CHAT_VIEWED,
    /** Staff ended a disputed deal for the buyer (held money is refunded). */
    DEAL_CANCELLED_BY_STAFF,
    /** Staff ended a disputed deal for the seller (held money is released). */
    DEAL_COMPLETED_BY_STAFF,
    /** An admin transferred held money back to the buyer by hand. */
    PAYMENT_REFUNDED,
    /** An admin transferred held money to the seller by hand. */
    PAYMENT_RELEASED,
    /** An admin took up, paid out, rejected or failed a wallet withdrawal. */
    WITHDRAWAL_DECIDED,
    /** An admin added or changed a gift in the Campus Points store. */
    GIFT_CONFIGURED,
    /** An admin took up, delivered or rejected a gift redemption. */
    GIFT_REDEMPTION_DECIDED,
    /** Staff settled a reported deal (money, sanctions, listing) in one decision. */
    CASE_DECIDED,
    /** Staff read the private messages between a reviewer and the reviewed person. */
    REVIEW_THREAD_VIEWED,
    /** Staff kept a review visible but made it count less in the reputation score. */
    REVIEW_WEIGHT_REDUCED,
    REVIEW_WEIGHT_RESTORED,
    /** A moderator added an internal note about a user. */
    STAFF_NOTE_ADDED
}
