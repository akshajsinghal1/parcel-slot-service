package dev.akshaj.parcelslots.booking;

import java.time.Instant;
import java.util.UUID;

public record BookingView(
        UUID bookingId,
        UUID holdId,
        long slotId,
        String orderId,
        BookingStatus status,
        Instant createdAt,
        Instant cancelledAt) {

    static BookingView from(Booking booking) {
        return new BookingView(
                booking.getId(),
                booking.getHoldId(),
                booking.getSlotId(),
                booking.getOrderId(),
                booking.getStatus(),
                booking.getCreatedAt(),
                booking.getCancelledAt());
    }
}
