package com.campusflow.user.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record BioRequest(@NotNull @Size(max = 160) String bio) {
}
