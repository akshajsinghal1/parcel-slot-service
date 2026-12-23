package dev.akshaj.parcelslots.slot;

import java.time.LocalDate;
import java.time.LocalTime;

/** What a shopper sees when picking a delivery window. Also the value cached in Redis. */
public record SlotAvailability(
        long slotId,
        String hubId,
        LocalDate date,
        LocalTime windowStart,
        LocalTime windowEnd,
        int capacity,
        int remaining) {

    static SlotAvailability from(DeliverySlot slot) {
        return new SlotAvailability(
                slot.getId(),
                slot.getHubId(),
                slot.getSlotDate(),
                slot.getWindowStart(),
                slot.getWindowEnd(),
                slot.getCapacity(),
                slot.remaining());
    }
}
