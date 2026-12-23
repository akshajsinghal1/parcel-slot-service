package dev.akshaj.parcelslots.booking;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/** A confirmed delivery appointment, created from exactly one hold. */
@Entity
@Table(name = "booking")
public class Booking implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "hold_id", nullable = false)
    private UUID holdId;

    @Column(name = "slot_id", nullable = false)
    private Long slotId;

    @Column(name = "order_id", nullable = false, length = 40)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private BookingStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Transient
    private boolean isNew = true;

    protected Booking() {
        // for JPA
    }

    public Booking(UUID id, UUID holdId, long slotId, String orderId, Instant createdAt) {
        this.id = id;
        this.holdId = holdId;
        this.slotId = slotId;
        this.orderId = orderId;
        this.status = BookingStatus.CONFIRMED;
        this.createdAt = createdAt;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        this.isNew = false;
    }

    public UUID getHoldId() {
        return holdId;
    }

    public Long getSlotId() {
        return slotId;
    }

    public String getOrderId() {
        return orderId;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
