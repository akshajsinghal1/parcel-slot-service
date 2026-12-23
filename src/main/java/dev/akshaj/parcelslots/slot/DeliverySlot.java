package dev.akshaj.parcelslots.slot;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One delivery window at one hub on one day, e.g. HUB-EAST-1 on 2030-01-16 from 08:00 to 10:00.
 * {@code reserved} counts active holds plus confirmed bookings and is only changed by the
 * conditional updates in {@link DeliverySlotRepository}.
 */
@Entity
@Table(name = "delivery_slot")
public class DeliverySlot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "hub_id", nullable = false, length = 20)
    private String hubId;

    @Column(name = "slot_date", nullable = false)
    private LocalDate slotDate;

    @Column(name = "window_start", nullable = false)
    private LocalTime windowStart;

    @Column(name = "window_end", nullable = false)
    private LocalTime windowEnd;

    @Column(nullable = false)
    private int capacity;

    @Column(nullable = false)
    private int reserved;

    protected DeliverySlot() {
        // for JPA
    }

    public DeliverySlot(String hubId, LocalDate slotDate, LocalTime windowStart, LocalTime windowEnd, int capacity) {
        this.hubId = hubId;
        this.slotDate = slotDate;
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.capacity = capacity;
        this.reserved = 0;
    }

    /** When the delivery window opens, as an instant, given the hub's time zone. */
    public Instant opensAt(ZoneId hubZone) {
        return slotDate.atTime(windowStart).atZone(hubZone).toInstant();
    }

    public int remaining() {
        return capacity - reserved;
    }

    public Long getId() {
        return id;
    }

    public String getHubId() {
        return hubId;
    }

    public LocalDate getSlotDate() {
        return slotDate;
    }

    public LocalTime getWindowStart() {
        return windowStart;
    }

    public LocalTime getWindowEnd() {
        return windowEnd;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getReserved() {
        return reserved;
    }
}
