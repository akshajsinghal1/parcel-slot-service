package dev.akshaj.parcelslots.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.hold.HoldStatus;
import dev.akshaj.parcelslots.hold.SlotHold;
import dev.akshaj.parcelslots.hold.SlotHoldRepository;
import dev.akshaj.parcelslots.slot.DeliverySlotRepository;
import dev.akshaj.parcelslots.slot.SlotCapacityEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    private static final Instant NOW = Instant.parse("2030-01-15T12:00:00Z");
    private static final long SLOT_ID = 42L;

    @Mock
    private BookingRepository bookings;
    @Mock
    private SlotHoldRepository holds;
    @Mock
    private DeliverySlotRepository slots;
    @Mock
    private SlotCapacityEvents capacityEvents;

    private BookingService service;

    @BeforeEach
    void setUp() {
        service = new BookingService(bookings, holds, slots, capacityEvents, Clock.fixed(NOW, ZoneOffset.UTC),
                new SimpleMeterRegistry());
    }

    @Test
    void confirmsAnActiveHold() {
        SlotHold hold = holdExpiringAt(NOW.plusSeconds(60));
        when(holds.findById(hold.getId())).thenReturn(Optional.of(hold));
        when(holds.transitionIfUnexpired(hold.getId(), HoldStatus.HELD, HoldStatus.CONFIRMED, NOW)).thenReturn(1);

        BookingView booking = service.confirm(hold.getId());

        assertThat(booking.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(booking.holdId()).isEqualTo(hold.getId());
        assertThat(booking.orderId()).isEqualTo("ORDER-1");
        verify(bookings).saveAndFlush(any(Booking.class));
    }

    @Test
    void refusesAHoldWhoseTtlHasPassed() {
        SlotHold hold = holdExpiringAt(NOW.minusSeconds(1));
        when(holds.findById(hold.getId())).thenReturn(Optional.of(hold));
        when(holds.transitionIfUnexpired(hold.getId(), HoldStatus.HELD, HoldStatus.CONFIRMED, NOW)).thenReturn(0);

        assertThatThrownBy(() -> service.confirm(hold.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.HOLD_EXPIRED));
        verify(bookings, never()).saveAndFlush(any());
    }

    @Test
    void refusesASecondBookingForTheSameOrder() {
        SlotHold hold = holdExpiringAt(NOW.plusSeconds(60));
        when(holds.findById(hold.getId())).thenReturn(Optional.of(hold));
        when(holds.transitionIfUnexpired(hold.getId(), HoldStatus.HELD, HoldStatus.CONFIRMED, NOW)).thenReturn(1);
        when(bookings.saveAndFlush(any(Booking.class)))
                .thenThrow(new DataIntegrityViolationException("uq_booking_active_order"));

        assertThatThrownBy(() -> service.confirm(hold.getId()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ORDER_ALREADY_BOOKED));
    }

    @Test
    void cancellingTwiceReturnsCapacityOnce() {
        Booking booking = new Booking(UUID.randomUUID(), UUID.randomUUID(), SLOT_ID, "ORDER-1", NOW);
        when(bookings.findById(booking.getId())).thenReturn(Optional.of(booking));
        when(bookings.transition(booking.getId(), BookingStatus.CONFIRMED, BookingStatus.CANCELLED, NOW))
                .thenReturn(1, 0);

        service.cancel(booking.getId());
        service.cancel(booking.getId());

        verify(slots, times(1)).release(SLOT_ID);
        verify(capacityEvents, times(1)).capacityChanged(SLOT_ID);
    }

    private static SlotHold holdExpiringAt(Instant expiresAt) {
        return new SlotHold(UUID.randomUUID(), SLOT_ID, "ORDER-1", NOW.minusSeconds(300), expiresAt);
    }
}
