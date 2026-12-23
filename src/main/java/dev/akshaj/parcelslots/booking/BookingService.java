package dev.akshaj.parcelslots.booking;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.hold.HoldStatus;
import dev.akshaj.parcelslots.hold.SlotHold;
import dev.akshaj.parcelslots.hold.SlotHoldRepository;
import dev.akshaj.parcelslots.slot.DeliverySlotRepository;
import dev.akshaj.parcelslots.slot.SlotCapacityEvents;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingService {

    private final BookingRepository bookings;
    private final SlotHoldRepository holds;
    private final DeliverySlotRepository slots;
    private final SlotCapacityEvents capacityEvents;
    private final Clock clock;
    private final Counter confirmed;
    private final Counter cancelled;

    BookingService(BookingRepository bookings, SlotHoldRepository holds, DeliverySlotRepository slots,
            SlotCapacityEvents capacityEvents, Clock clock, MeterRegistry meters) {
        this.bookings = bookings;
        this.holds = holds;
        this.slots = slots;
        this.capacityEvents = capacityEvents;
        this.clock = clock;
        this.confirmed = meters.counter("slots.bookings", "outcome", "confirmed");
        this.cancelled = meters.counter("slots.bookings", "outcome", "cancelled");
    }

    /**
     * Turns an active hold into a booking. The hold's reserved unit carries over, so capacity does not
     * change. If the order already has a booking, the filtered unique index rejects the insert and the
     * whole transaction, including the hold transition, rolls back.
     */
    @Transactional
    public BookingView confirm(UUID holdId) {
        SlotHold hold = holds.findById(holdId).orElseThrow(() -> ApiException.notFound("Hold", holdId));
        Instant now = clock.instant();

        if (holds.transitionIfUnexpired(holdId, HoldStatus.HELD, HoldStatus.CONFIRMED, now) == 0) {
            throw whyNotConfirmable(holdId);
        }

        Booking booking = new Booking(UUID.randomUUID(), holdId, hold.getSlotId(), hold.getOrderId(), now);
        try {
            bookings.saveAndFlush(booking);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.ORDER_ALREADY_BOOKED,
                    "Order " + hold.getOrderId() + " already has a confirmed booking");
        }
        confirmed.increment();
        return BookingView.from(booking);
    }

    @Transactional(readOnly = true)
    public BookingView get(UUID bookingId) {
        return bookings.findById(bookingId).map(BookingView::from)
                .orElseThrow(() -> ApiException.notFound("Booking", bookingId));
    }

    /** Cancels a booking and returns its capacity. Cancelling twice is a no-op. */
    @Transactional
    public BookingView cancel(UUID bookingId) {
        Booking booking = bookings.findById(bookingId).orElseThrow(() -> ApiException.notFound("Booking", bookingId));
        if (bookings.transition(bookingId, BookingStatus.CONFIRMED, BookingStatus.CANCELLED, clock.instant()) == 1) {
            slots.release(booking.getSlotId());
            capacityEvents.capacityChanged(booking.getSlotId());
            cancelled.increment();
        }
        return bookings.findById(bookingId).map(BookingView::from).orElseThrow();
    }

    /** Re-reads the hold after a failed transition, so the error reflects its current state. */
    private ApiException whyNotConfirmable(UUID holdId) {
        SlotHold current = holds.findById(holdId).orElseThrow(() -> ApiException.notFound("Hold", holdId));
        return switch (current.getStatus()) {
            // HELD here means the TTL passed but the reaper has not swept the hold yet.
            case HELD, EXPIRED -> new ApiException(ErrorCode.HOLD_EXPIRED,
                    "Hold " + holdId + " expired at " + current.getExpiresAt());
            case CONFIRMED -> new ApiException(ErrorCode.HOLD_NOT_ACTIVE, "Hold " + holdId + " is already confirmed");
            case RELEASED -> new ApiException(ErrorCode.HOLD_NOT_ACTIVE, "Hold " + holdId + " was released");
        };
    }
}
