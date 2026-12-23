package dev.akshaj.parcelslots.booking;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record CreateBookingRequest(@NotNull UUID holdId) {
}
