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
    /** Emailed: the giver says the item was handed over, the receiver has a few days to confirm. */
    EXCHANGE_DELIVERED(true),
    /** Emailed: the receiver says they did not get the item. */
    EXCHANGE_NOT_RECEIVED(true),
    /** Emailed: the buyer paid online; the money is held until the hand-over. */
    PAYMENT_RECEIVED(true),
    /** Emailed: money is waiting to be refunded to the user (they may need to add a bank account). */
    PAYMENT_REFUND_PENDING(true),
    /** Emailed: an admin transferred money to the user (refund or payout for a sale). */
    PAYOUT_SENT(true),
    /** Emailed: the seller shipped the item, with the tracking code. */
    EXCHANGE_SHIPPED(true),
    /** Emailed: an accepted meetup deal has not moved for a week and will be cancelled soon. */
    EXCHANGE_STALE(true),
    /** Emailed: the user spoiled a deal (shown to the people they trade with). */
    DEAL_STRIKE(true),
    /** Emailed: a staff warning about the user's behaviour. */
    ACCOUNT_WARNING(true),
    /** The writer changed a review about the user, or marked it resolved. */
    REVIEW_UPDATED(false),
    /** The other side wrote privately about a review. */
    REVIEW_MESSAGE(false),
    /** Emailed: a step of an item return (requested, sent back, received, disputed). */
    EXCHANGE_RETURN(true),
    /** Emailed: the bank account money is paid into was changed (so an account takeover is noticed). */
    PAYOUT_ACCOUNT_CHANGED(true),
    /** Emailed: money from a sale or a refund was added to the user's CampusFlow wallet. */
    WALLET_CREDITED(true),
    /** Emailed: a withdrawal was taken up, paid out, rejected or failed. */
    WITHDRAWAL_UPDATED(true),
    /** Emailed: an admin took up, delivered or rejected a gift the student redeemed with Campus Points. */
    GIFT_REDEMPTION_UPDATED(true);

    private final boolean emailed;

    NotificationType(boolean emailed) {
        this.emailed = emailed;
    }

    /** Important types are also emailed, unless the user turned email notifications off. */
    public boolean isEmailed() {
        return emailed;
    }
}
