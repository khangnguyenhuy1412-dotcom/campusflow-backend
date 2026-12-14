package com.campusflow.support.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * One decision that settles a reported deal: who gets the money, what happens to each side, and
 * whether the listing goes. Everything is applied together, notified and written to the audit log.
 *
 * @param outcome        REFUND_BUYER (deal cancelled if still open, money back), RELEASE_TO_SELLER (deal
 *                       completed if still open, money to the seller), SPLIT (refundAmount back to the
 *                       buyer, the rest to the seller)
 * @param refundAmount   the buyer's part, SPLIT only
 * @param reason         shown to both sides and kept in the audit log
 * @param buyerSanction  what happens to the buyer
 * @param sellerSanction what happens to the seller
 * @param removeItem     take the listing down (fake, prohibited, not as described...)
 * @param closeTickets   post the decision in the open problem conversations about the deal and close them
 */
public record CaseDecisionRequest(
        @NotNull Outcome outcome,
        @DecimalMin("1000") @Digits(integer = 9, fraction = 0) BigDecimal refundAmount,
        @NotBlank @Size(max = 500) String reason,
        Sanction buyerSanction,
        Sanction sellerSanction,
        Boolean removeItem,
        Boolean closeTickets) {

    public boolean removesItem() {
        return Boolean.TRUE.equals(removeItem);
    }

    public boolean closesTickets() {
        return Boolean.TRUE.equals(closeTickets);
    }

    public enum Outcome {
        REFUND_BUYER,
        RELEASE_TO_SELLER,
        SPLIT
    }

    public enum Sanction {
        NONE,
        /** Recorded and notified, does not count towards a block. */
        WARNING,
        /** One strike (three in 30 days block trading for 7 days). */
        STRIKE,
        /** Trading blocked for 7 days straight away. */
        BLOCK_7_DAYS,
        /** Account banned (permanent, can be lifted by an admin). */
        BAN
    }
}
