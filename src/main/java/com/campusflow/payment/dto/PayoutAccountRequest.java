package com.campusflow.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The holder is not asked for: it is always the user's own name. */
public record PayoutAccountRequest(
        @NotBlank @Size(min = 2, max = 100) String bankName,
        @NotBlank @Pattern(regexp = "\\d{6,19}", message = "must be 6 to 19 digits") String accountNumber) {
}
