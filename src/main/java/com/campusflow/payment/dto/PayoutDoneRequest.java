package com.campusflow.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param reference the bank transaction reference of the admin's transfer */
public record PayoutDoneRequest(@NotBlank @Size(max = 100) String reference) {
}
