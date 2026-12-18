package com.campusflow.notification.entity;

public enum NotificationType {
    EXCHANGE_REQUESTED(true),
    EXCHANGE_ACCEPTED(true),
    EXCHANGE_REJECTED(false),
    /** Emailed: the other person may be on the way to a meeting. */
    EXCHANGE_CANCELLED(true),
    EXCHANGE_COMPLETED(false),
    REVIEW_RECEIVED(false),
    /** Tells a reporter that their report was handled. */
    REPORT_RESOLVED(false),
    /** Tells an owner that a moderator removed their listing. */
    ITEM_REMOVED(true),
    /** A new listing matches the user's "Cần tìm" post. */
    WANTED_MATCH(true),
    /** The reviewed person answered the user's review. */
    REVIEW_REPLIED(false),
    /** A moderator hid the user's review. */
    REVIEW_HIDDEN(false),
    /** The moderation team wrote in a support ticket. */
    SUPPORT_REPLY(true),
    /** Someone commented on the user's listing. */
    ITEM_COMMENTED(false),
    /** Someone replied to the user's comment. */
    COMMENT_REPLIED(false),
    /** The user's listing was hidden automatically because it was not refreshed for a long time. */
    ITEM_EXPIRED(true),
    /** The other side proposed a new price. */
    PRICE_COUNTER_OFFER(false),
    /** The other side proposed (or changed) where and when to meet. */
    MEETUP_PROPOSED(false),
    MEETUP_CONFIRMED(false),
    /** Emailed: sent shortly before the meeting. */
    MEETUP_REMINDER(true),
    /** A seller the user follows listed something new. */
    FOLLOWED_SELLER_LISTED(false),
    /** Emailed: the seller has to answer a complaint about a completed deal. */
    DISPUTE_OPENED(true),
    DISPUTE_RESPONDED(false),
    /** Emailed to both sides: the moderators decided a complaint. */
    DISPUTE_RESOLVED(true),
    /** Someone offered help for the user's urgent request. */
    URGENT_RESPONSE(false),
    /** The requester picked the user as helper (contact details are now shared). */
    URGENT_HELPER_CHOSEN(false),
    ESCROW_UPDATED(false);

    private final boolean emailed;

    NotificationType(boolean emailed) {
        this.emailed = emailed;
    }

    /** Important types are also emailed, unless the user turned email notifications off. */
    public boolean isEmailed() {
        return emailed;
    }
}
