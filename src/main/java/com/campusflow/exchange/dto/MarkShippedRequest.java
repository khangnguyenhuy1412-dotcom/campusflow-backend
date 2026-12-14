package com.campusflow.exchange.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param carrier      the delivery company (GHN, GHTK, Viettel Post...)
 * @param trackingCode the waybill number, entered by hand; letters, digits and dashes only
 */
public record MarkShippedRequest(
        @NotBlank @Size(max = 60) String carrier,
        @NotBlank @Size(min = 4, max = 60) @Pattern(regexp = "[A-Za-z0-9._-]+",
                message = "must contain only letters, digits, dots, dashes or underscores") String trackingCode) {
}
