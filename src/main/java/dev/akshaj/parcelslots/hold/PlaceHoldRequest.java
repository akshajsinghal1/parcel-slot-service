package dev.akshaj.parcelslots.hold;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PlaceHoldRequest(
        @NotNull @Positive Long slotId,
        @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9-]+", message = "must contain only letters, digits and '-'")
        String orderId) {
}
