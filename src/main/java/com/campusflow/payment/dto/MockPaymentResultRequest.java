package com.campusflow.payment.dto;

import jakarta.validation.constraints.NotNull;

/** What the buyer chose on the simulated bank page. */
public record MockPaymentResultRequest(@NotNull Boolean success) {
}
