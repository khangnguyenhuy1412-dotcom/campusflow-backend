package com.campusflow.exchange.entity;

/** How the item reaches the buyer. */
public enum DeliveryMethod {
    /** The two students meet on campus. */
    MEETUP,
    /**
     * The seller sends the item through a delivery company. Only for priced SALE listings: the buyer
     * pays online first (price + shipping fee), because nobody hands over cash.
     */
    SHIPPING
}
