package dev.akshaj.parcelslots.slot;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Keeps the availability cache in step with capacity changes. Eviction runs only after the
 * transaction commits: evicting earlier would let a concurrent reader re-cache the old value, and a
 * rolled-back change should not touch the cache at all.
 */
@Component
public class SlotCapacityEvents {

    private final DeliverySlotRepository slots;
    private final ApplicationEventPublisher publisher;
    private final AvailabilityCache cache;

    SlotCapacityEvents(DeliverySlotRepository slots, ApplicationEventPublisher publisher, AvailabilityCache cache) {
        this.slots = slots;
        this.publisher = publisher;
        this.cache = cache;
    }

    /** Call inside the transaction that changed the slot's reserved count. */
    public void capacityChanged(long slotId) {
        slots.findById(slotId).ifPresent(slot ->
                publisher.publishEvent(new SlotCapacityChanged(slot.getHubId(), slot.getSlotDate())));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void evictAfterCommit(SlotCapacityChanged event) {
        cache.evict(event.hubId(), event.date());
    }
}
