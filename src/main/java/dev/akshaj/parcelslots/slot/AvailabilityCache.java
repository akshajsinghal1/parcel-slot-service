package dev.akshaj.parcelslots.slot;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Read-through cache of slot availability for one hub and day. Implementations must never throw:
 * a cache failure should degrade to a database read, not fail the request.
 */
public interface AvailabilityCache {

    Optional<List<SlotAvailability>> get(String hubId, LocalDate date);

    void put(String hubId, LocalDate date, List<SlotAvailability> slots);

    void evict(String hubId, LocalDate date);
}
