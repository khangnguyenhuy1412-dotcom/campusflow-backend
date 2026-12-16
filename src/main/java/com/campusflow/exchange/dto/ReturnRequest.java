package com.campusflow.exchange.dto;

import com.campusflow.exchange.entity.ReturnReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * @param reason why the item goes back (any reason is accepted; the receiver pays the postage)
 * @param note   optional details for the giver
 */
public record ReturnRequest(@NotNull ReturnReason reason, @Size(max = 500) String note) {
}
