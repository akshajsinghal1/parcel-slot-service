package dev.akshaj.parcelslots.hold;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.slot.DeliverySlot;
import dev.akshaj.parcelslots.slot.DeliverySlotRepository;
import dev.akshaj.parcelslots.slot.Hub;
import dev.akshaj.parcelslots.slot.HubRepository;
import dev.akshaj.parcelslots.slot.SlotCapacityEvents;
import dev.akshaj.parcelslots.support.TestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HoldServiceTest {

    /** 07:00 in New York, so windows later today and tomorrow are still open. */
    private static final Instant NOW = Instant.parse("2030-01-15T12:00:00Z");
    private static final long SLOT_ID = 42L;
    private static final Hub HUB = new Hub("HUB-EAST-1", "East Coast Hub 1", "America/New_York", 12);

    @Mock
    private DeliverySlotRepository slots;
    @Mock
    private HubRepository hubs;
    @Mock
    private SlotHoldRepository holds;
    @Mock
    private SlotCapacityEvents capacityEvents;

    private HoldService service;

    @BeforeEach
    void setUp() {
        service = new HoldService(slots, hubs, holds, capacityEvents, Clock.fixed(NOW, ZoneOffset.UTC),
                TestProperties.defaults(), new SimpleMeterRegistry());
    }

    @Test
    void placesAHoldThatExpiresAfterTheTtl() {
        givenSlotOn(LocalDate.of(2030, 1, 16));
        when(slots.tryReserve(SLOT_ID)).thenReturn(1);
        when(holds.save(any(SlotHold.class))).thenAnswer(invocation -> invocation.getArgument(0));

        HoldView hold = service.placeHold(SLOT_ID, "ORDER-1");

        assertThat(hold.status()).isEqualTo(HoldStatus.HELD);
        assertThat(hold.slotId()).isEqualTo(SLOT_ID);
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(TestProperties.HOLD_TTL));
        verify(capacityEvents).capacityChanged(SLOT_ID);
    }

    @Test
    void rejectsTheHoldWhenTheSlotIsFull() {
        givenSlotOn(LocalDate.of(2030, 1, 16));
        when(slots.tryReserve(SLOT_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.placeHold(SLOT_ID, "ORDER-1"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.SLOT_FULL));
        verify(holds, never()).save(any());
        verifyNoInteractions(capacityEvents);
    }

    @Test
    void rejectsTheHoldOnceTheWindowHasStarted() {
        givenSlotOn(LocalDate.of(2030, 1, 14));

        assertThatThrownBy(() -> service.placeHold(SLOT_ID, "ORDER-1"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.SLOT_CLOSED));
        verify(slots, never()).tryReserve(anyLong());
    }

    @Test
    void expiringReturnsCapacityOnlyForTheCallThatWinsTheTransition() {
        UUID holdId = UUID.randomUUID();
        when(holds.transitionIfExpired(holdId, HoldStatus.HELD, HoldStatus.EXPIRED, NOW)).thenReturn(1, 0);

        assertThat(service.expire(holdId, SLOT_ID)).isTrue();
        assertThat(service.expire(holdId, SLOT_ID)).isFalse();

        verify(slots, times(1)).release(SLOT_ID);
    }

    @Test
    void releasingAConfirmedHoldIsRejected() {
        SlotHold hold = new SlotHold(UUID.randomUUID(), SLOT_ID, "ORDER-1", NOW, NOW.plus(TestProperties.HOLD_TTL));
        SlotHold confirmed = confirmedCopyOf(hold);
        when(holds.findById(hold.getId())).thenReturn(Optional.of(hold), Optional.of(confirmed));
        when(holds.transition(hold.getId(), HoldStatus.HELD, HoldStatus.RELEASED)).thenReturn(0);

        assertThatThrownBy(() -> service.release(hold.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.HOLD_NOT_ACTIVE));
        verify(slots, never()).release(anyLong());
    }

    private void givenSlotOn(LocalDate date) {
        DeliverySlot slot = new DeliverySlot(HUB.getId(), date, LocalTime.of(8, 0), LocalTime.of(10, 0), 12);
        when(slots.findById(SLOT_ID)).thenReturn(Optional.of(slot));
        when(hubs.findById(HUB.getId())).thenReturn(Optional.of(HUB));
    }

    /** The entity has no status setter (only SQL changes it), so build what a re-read would return. */
    private static SlotHold confirmedCopyOf(SlotHold hold) {
        SlotHold copy = new SlotHold(hold.getId(), hold.getSlotId(), hold.getOrderId(), hold.getCreatedAt(),
                hold.getExpiresAt());
        ReflectionTestUtils.setField(copy, "status", HoldStatus.CONFIRMED);
        return copy;
    }
}
