package com.campusflow.exchange.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The giver's explanation of what is wrong with the returned item (staff and the receiver see it). */
public record ReturnDisputeRequest(@NotBlank @Size(min = 10, max = 500) String note) {
}
