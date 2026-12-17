package com.campusflow.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record BadgePinsRequest(@NotNull @Size(max = 3) List<@NotBlank @Size(max = 40) String> codes) {
}
