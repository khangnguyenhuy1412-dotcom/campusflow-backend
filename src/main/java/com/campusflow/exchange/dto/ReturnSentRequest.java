package com.campusflow.exchange.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Required for a shipped deal, empty when the item was handed back at a meetup.
 *
 * @param carrier      the delivery company of the return parcel
 * @param trackingCode its waybill number; letters, digits and dashes only
 */
public record ReturnSentRequest(
        @Size(max = 60) String carrier,
        @Size(max = 60) @Pattern(regexp = "[A-Za-z0-9._-]*",
                message = "must contain only letters, digits, dots, dashes or underscores") String trackingCode) {
}
