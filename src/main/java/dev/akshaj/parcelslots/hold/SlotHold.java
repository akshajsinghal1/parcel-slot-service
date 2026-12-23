package dev.akshaj.parcelslots.hold;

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

/**
 * A short-lived claim on one unit of a slot's capacity while the shopper finishes checkout.
 *
 * <p>Implements {@link Persistable} because the id is assigned in Java: without it, Spring Data sees a
 * non-null id, assumes the row exists, and issues a SELECT before every INSERT.
 */
@Entity
@Table(name = "slot_hold")
public class SlotHold implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "slot_id", nullable = false)
    private Long slotId;

    @Column(name = "order_id", nullable = false, length = 40)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private HoldStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew = true;

    protected SlotHold() {
        // for JPA
    }

    public SlotHold(UUID id, long slotId, String orderId, Instant createdAt, Instant expiresAt) {
        this.id = id;
        this.slotId = slotId;
        this.orderId = orderId;
        this.status = HoldStatus.HELD;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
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

    public Long getSlotId() {
        return slotId;
    }

    public String getOrderId() {
        return orderId;
    }

    public HoldStatus getStatus() {
        return status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
