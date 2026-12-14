package com.campusflow.exchange.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Staff end a deal that the two sides cannot settle themselves.
 *
 * @param outcome REFUND_BUYER cancels the deal (held money goes back to the buyer); RELEASE_TO_SELLER
 *                completes it (held money goes to the seller)
 * @param reason  shown to both sides and kept in the audit log
 */
public record StaffDealDecisionRequest(@NotNull Outcome outcome, @NotBlank @Size(max = 500) String reason) {

    public enum Outcome {
        REFUND_BUYER,
        RELEASE_TO_SELLER
    }
}
