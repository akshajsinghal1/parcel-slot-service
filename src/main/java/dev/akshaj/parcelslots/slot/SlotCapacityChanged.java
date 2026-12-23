package dev.akshaj.parcelslots.slot;

import java.time.LocalDate;

/** Published inside a transaction whenever a slot's reserved count changes. */
public record SlotCapacityChanged(String hubId, LocalDate date) {
}
