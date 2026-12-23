package dev.akshaj.parcelslots.hold;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.config.SlotProperties;
import dev.akshaj.parcelslots.slot.DeliverySlot;
import dev.akshaj.parcelslots.slot.DeliverySlotRepository;
import dev.akshaj.parcelslots.slot.Hub;
import dev.akshaj.parcelslots.slot.HubRepository;
import dev.akshaj.parcelslots.slot.SlotCapacityEvents;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HoldService {

    private final DeliverySlotRepository slots;
    private final HubRepository hubs;
    private final SlotHoldRepository holds;
    private final SlotCapacityEvents capacityEvents;
    private final Clock clock;
    private final Duration holdTtl;
    private final Counter placed;
    private final Counter rejectedFull;
    private final Counter expired;

    HoldService(DeliverySlotRepository slots, HubRepository hubs, SlotHoldRepository holds,
            SlotCapacityEvents capacityEvents, Clock clock, SlotProperties properties, MeterRegistry meters) {
        this.slots = slots;
        this.hubs = hubs;
        this.holds = holds;
        this.capacityEvents = capacityEvents;
        this.clock = clock;
        this.holdTtl = properties.holdTtl();
        this.placed = meters.counter("slots.holds", "outcome", "placed");
        this.rejectedFull = meters.counter("slots.holds", "outcome", "rejected_full");
        this.expired = meters.counter("slots.holds", "outcome", "expired");
    }

    /**
     * Reserves one unit of the slot for {@code slots.hold-ttl}. The capacity check and increment happen
     * in one conditional UPDATE, so this is safe under any amount of concurrency.
     */
    @Transactional
    public HoldView placeHold(long slotId, String orderId) {
        DeliverySlot slot = slots.findById(slotId).orElseThrow(() -> ApiException.notFound("Slot", slotId));
        Hub hub = hubs.findById(slot.getHubId()).orElseThrow(() -> ApiException.notFound("Hub", slot.getHubId()));
        Instant now = clock.instant();

        if (!slot.opensAt(hub.zoneId()).isAfter(now)) {
            throw new ApiException(ErrorCode.SLOT_CLOSED, "Slot " + slotId + " has already started");
        }
        if (slots.tryReserve(slotId) == 0) {
            rejectedFull.increment();
            throw new ApiException(ErrorCode.SLOT_FULL, "Slot " + slotId + " has no capacity left");
        }

        SlotHold hold = holds.save(new SlotHold(UUID.randomUUID(), slotId, orderId, now, now.plus(holdTtl)));
        capacityEvents.capacityChanged(slotId);
        placed.increment();
        return HoldView.from(hold);
    }

    @Transactional(readOnly = true)
    public HoldView get(UUID holdId) {
        return holds.findById(holdId).map(HoldView::from).orElseThrow(() -> ApiException.notFound("Hold", holdId));
    }

    /** The shopper abandoned checkout. Releasing an already released or expired hold is a no-op. */
    @Transactional
    public void release(UUID holdId) {
        SlotHold hold = holds.findById(holdId).orElseThrow(() -> ApiException.notFound("Hold", holdId));
        if (holds.transition(holdId, HoldStatus.HELD, HoldStatus.RELEASED) == 1) {
            slots.release(hold.getSlotId());
            capacityEvents.capacityChanged(hold.getSlotId());
            return;
        }
        HoldStatus current = holds.findById(holdId).map(SlotHold::getStatus).orElseThrow();
        if (current == HoldStatus.CONFIRMED) {
            throw new ApiException(ErrorCode.HOLD_NOT_ACTIVE,
                    "Hold " + holdId + " is already confirmed; cancel the booking instead");
        }
    }

    /**
     * Expires one hold whose TTL has passed and returns its capacity. Returns false if the hold was
     * confirmed, released or expired by another replica first.
     */
    @Transactional
    public boolean expire(UUID holdId, long slotId) {
        if (holds.transitionIfExpired(holdId, HoldStatus.HELD, HoldStatus.EXPIRED, clock.instant()) == 0) {
            return false;
        }
        slots.release(slotId);
        capacityEvents.capacityChanged(slotId);
        expired.increment();
        return true;
    }
}
