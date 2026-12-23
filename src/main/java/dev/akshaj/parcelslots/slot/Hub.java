package dev.akshaj.parcelslots.slot;

import java.time.ZoneId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A delivery hub (cross-dock) that runs trucks in fixed delivery windows. */
@Entity
@Table(name = "hub")
public class Hub {

    @Id
    @Column(length = 20)
    private String id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "time_zone", nullable = false, length = 40)
    private String timeZone;

    /** Stops a hub can serve per delivery window; copied onto each new slot. */
    @Column(name = "slot_capacity", nullable = false)
    private int slotCapacity;

    protected Hub() {
        // for JPA
    }

    public Hub(String id, String name, String timeZone, int slotCapacity) {
        this.id = id;
        this.name = name;
        this.timeZone = timeZone;
        this.slotCapacity = slotCapacity;
    }

    public ZoneId zoneId() {
        return ZoneId.of(timeZone);
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getTimeZone() {
        return timeZone;
    }

    public int getSlotCapacity() {
        return slotCapacity;
    }
}
