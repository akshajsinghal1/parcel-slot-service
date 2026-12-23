package dev.akshaj.parcelslots.hold;

import java.time.Instant;
import java.util.UUID;

public record HoldView(UUID holdId, long slotId, String orderId, HoldStatus status, Instant expiresAt) {

    static HoldView from(SlotHold hold) {
        return new HoldView(hold.getId(), hold.getSlotId(), hold.getOrderId(), hold.getStatus(), hold.getExpiresAt());
    }
}
